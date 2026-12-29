package com.eventflow.payment.messaging;

import com.eventflow.payment.domain.DomainEvent;
import com.eventflow.payment.service.PaymentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.awspring.cloud.sqs.annotation.SqsListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Consumes ONLY InventoryReserved events (enforced by SNS FilterPolicy).
 * OrderCreated is never delivered to Payment Service.
 */
@Component
@ConditionalOnProperty(name = "eventflow.messaging.sqs-listener-enabled", havingValue = "true", matchIfMissing = true)
public class PaymentEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventConsumer.class);

    private final ObjectMapper objectMapper;
    private final PaymentService paymentService;

    public PaymentEventConsumer(ObjectMapper objectMapper, PaymentService paymentService) {
        this.objectMapper = objectMapper;
        this.paymentService = paymentService;
    }

    @SqsListener("${eventflow.messaging.payment-queue-name}")
    public void onMessage(String rawBody) throws Exception {
        DomainEvent event = objectMapper.readValue(rawBody, DomainEvent.class);
        MDC.put("correlationId", event.correlationId());
        MDC.put("eventId", event.eventId());
        MDC.put("orderId", event.aggregateId());
        try {
            if (!"InventoryReserved".equals(event.eventType())) {
                log.warn("Unexpected eventType={} routed to payment queue; ignoring", event.eventType());
                return;
            }
            paymentService.processInventoryReserved(event);
        } finally {
            MDC.clear();
        }
    }
}
