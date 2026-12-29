package com.eventflow.payment.service;

import com.eventflow.payment.config.PaymentProperties;
import com.eventflow.payment.domain.DomainEvent;
import com.eventflow.payment.entity.OutboxEventEntity;
import com.eventflow.payment.entity.PaymentAttemptEntity;
import com.eventflow.payment.entity.PaymentEntity;
import com.eventflow.payment.entity.ProcessedEventEntity;
import com.eventflow.payment.repository.OutboxEventRepository;
import com.eventflow.payment.repository.PaymentAttemptRepository;
import com.eventflow.payment.repository.PaymentRepository;
import com.eventflow.payment.repository.ProcessedEventRepository;
import com.eventflow.payment.service.SimulatedPaymentGateway.GatewayOutcome;
import com.eventflow.payment.service.SimulatedPaymentGateway.GatewayResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    public static final String CONSUMER_NAME = "payment-worker";

    private final PaymentRepository paymentRepository;
    private final PaymentAttemptRepository attemptRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final SimulatedPaymentGateway gateway;
    private final ObjectMapper objectMapper;
    private final PaymentProperties props;

    public PaymentService(
            PaymentRepository paymentRepository,
            PaymentAttemptRepository attemptRepository,
            ProcessedEventRepository processedEventRepository,
            OutboxEventRepository outboxEventRepository,
            SimulatedPaymentGateway gateway,
            ObjectMapper objectMapper,
            PaymentProperties props
    ) {
        this.paymentRepository = paymentRepository;
        this.attemptRepository = attemptRepository;
        this.processedEventRepository = processedEventRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.gateway = gateway;
        this.objectMapper = objectMapper;
        this.props = props;
    }

    /**
     * Processes InventoryReserved idempotently inside ONE PostgreSQL ACID transaction:
     *   1. Checks transactional inbox (processed_events) + unique order_id ledger guard
     *   2. Calls simulated gateway with bounded exponential backoff + jitter on retryable errors
     *   3. Persists payments + payment_attempts + processed_events + outbox_events atomically
     *
     * Eliminates dual-write inconsistency between PostgreSQL and SNS.
     */
    @Transactional
    public PaymentEntity processInventoryReserved(DomainEvent event) {
        if (gateway.getConfig().forcePoisonPill()) {
            throw new IllegalStateException("Simulated poison-pill payment failure for DLQ testing");
        }

        var inboxKey = new ProcessedEventEntity.Key(CONSUMER_NAME, event.eventId());
        if (processedEventRepository.existsById(inboxKey)) {
            log.info("Duplicate InventoryReserved skipped by inbox eventId={} orderId={}",
                    event.eventId(), event.aggregateId());
            return paymentRepository.findByOrderId(event.aggregateId()).orElse(null);
        }

        String orderId = event.aggregateId();
        var existing = paymentRepository.findByOrderId(orderId);
        if (existing.isPresent()) {
            log.info("Duplicate payment skipped for existing orderId={} paymentId={}",
                    orderId, existing.get().getId());
            processedEventRepository.save(new ProcessedEventEntity(
                    CONSUMER_NAME, event.eventId(), event.eventType(), event.correlationId(), Instant.now()));
            return existing.get();
        }

        Map<String, Object> payload = event.payload() != null ? event.payload() : Map.of();
        String customerId = String.valueOf(payload.getOrDefault("customerId", "guest"));
        long amountCents = ((Number) payload.get("totalAmountCents")).longValue();
        String currency = String.valueOf(payload.getOrDefault("currency", "USD"));
        String transactionRef = "TXN-" + orderId;
        String idempotencyKey = "PAY-" + orderId;
        UUID paymentId = UUID.randomUUID();
        Instant now = Instant.now();

        int maxAttempts = Math.max(1, props.simulation().maxRetries());
        long baseBackoffMs = Math.max(1L, props.simulation().initialBackoffMs());
        List<PaymentAttemptEntity> attempts = new ArrayList<>();
        GatewayResult finalResult = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            finalResult = gateway.charge(transactionRef, customerId, amountCents, currency, attempt);
            String reqJson = toJson(Map.of(
                    "transactionRef", transactionRef,
                    "amountCents", amountCents,
                    "currency", currency,
                    "attempt", attempt
            ));
            attempts.add(new PaymentAttemptEntity(
                    UUID.randomUUID(),
                    paymentId,
                    attempt,
                    reqJson,
                    finalResult.responseCode(),
                    finalResult.message(),
                    finalResult.latencyMs(),
                    finalResult.outcome().name(),
                    Instant.now()
            ));

            if (finalResult.outcome() == GatewayOutcome.SUCCEEDED
                    || finalResult.outcome() == GatewayOutcome.PERMANENT_ERROR) {
                break;
            }

            if (attempt < maxAttempts) {
                long backoff = baseBackoffMs * (1L << (attempt - 1));
                long jitter = ThreadLocalRandom.current().nextLong(0, Math.max(1L, backoff / 2));
                sleepQuietly(backoff + jitter);
            }
        }

        boolean succeeded = finalResult != null && finalResult.outcome() == GatewayOutcome.SUCCEEDED;
        String paymentStatus = succeeded ? "SUCCEEDED" : "FAILED_PERMANENT";
        String failureCode = succeeded ? null : finalResult.responseCode();
        String failureReason = succeeded ? null : finalResult.message();
        String gatewayRef = succeeded ? finalResult.gatewayReference() : null;

        PaymentEntity payment = new PaymentEntity(
                paymentId,
                orderId,
                idempotencyKey,
                transactionRef,
                customerId,
                amountCents,
                currency,
                paymentStatus,
                attempts.size(),
                "SIMULATED_PAY",
                gatewayRef,
                failureCode,
                failureReason,
                event.correlationId(),
                now,
                now
        );

        paymentRepository.save(payment);
        attemptRepository.saveAll(attempts);
        processedEventRepository.save(new ProcessedEventEntity(
                CONSUMER_NAME, event.eventId(), event.eventType(), event.correlationId(), now));

        String outEventType = succeeded ? "PaymentSucceeded" : "PaymentFailed";
        String outEventId = UUID.randomUUID().toString();
        Map<String, Object> outPayload = new LinkedHashMap<>();
        outPayload.put("orderId", orderId);
        outPayload.put("paymentId", paymentId.toString());
        outPayload.put("transactionRef", transactionRef);
        outPayload.put("amountCents", amountCents);
        outPayload.put("currency", currency);
        outPayload.put("customerId", customerId);
        if (succeeded) {
            outPayload.put("gatewayReference", gatewayRef);
        } else {
            outPayload.put("failureCode", failureCode);
            outPayload.put("reason", failureReason);
        }

        DomainEvent outEvent = new DomainEvent(
                outEventId,
                outEventType,
                orderId,
                event.correlationId(),
                now,
                DomainEvent.CURRENT_SCHEMA_VERSION,
                outPayload
        );

        outboxEventRepository.save(new OutboxEventEntity(
                UUID.randomUUID(),
                "ORDER",
                orderId,
                outEventType,
                outEventId,
                event.correlationId(),
                toJson(outEvent),
                "PENDING",
                0,
                now,
                now
        ));

        log.info("Payment processed orderId={} status={} txRef={} attempts={} outboxEventType={} correlationId={}",
                orderId, paymentStatus, transactionRef, attempts.size(), outEventType, event.correlationId());
        return payment;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("JSON serialization failed", e);
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
