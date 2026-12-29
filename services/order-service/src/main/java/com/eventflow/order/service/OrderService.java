package com.eventflow.order.service;

import com.eventflow.order.config.OrderProperties;
import com.eventflow.order.domain.CatalogItem;
import com.eventflow.order.domain.DomainEvent;
import com.eventflow.order.domain.IdempotencyRecord;
import com.eventflow.order.domain.IdempotencyStatus;
import com.eventflow.order.domain.Order;
import com.eventflow.order.domain.OrderItem;
import com.eventflow.order.domain.OrderStatus;
import com.eventflow.order.dto.CreateOrderRequest;
import com.eventflow.order.dto.OrderItemRequest;
import com.eventflow.order.dto.OrderListResponse;
import com.eventflow.order.dto.OrderResponse;
import com.eventflow.order.dto.OrderStatsResponse;
import com.eventflow.order.exception.ApiException;
import com.eventflow.order.exception.IdempotencyKeyConflictException;
import com.eventflow.order.exception.OrderNotFoundException;
import com.eventflow.order.messaging.EventPublisher;
import com.eventflow.order.repository.IdempotencyRepository;
import com.eventflow.order.repository.InventoryCatalogReader;
import com.eventflow.order.repository.OrderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    public record CreateOrderResult(OrderResponse response, boolean replayed, int statusCode) {}

    private final OrderRepository orderRepository;
    private final IdempotencyRepository idempotencyRepository;
    private final InventoryCatalogReader catalogReader;
    private final EventPublisher eventPublisher;
    private final RequestHasher requestHasher;
    private final ObjectMapper objectMapper;
    private final OrderProperties props;
    private final Counter ordersCreatedCounter;
    private final Counter idempotencyReplayCounter;

    public OrderService(
            OrderRepository orderRepository,
            IdempotencyRepository idempotencyRepository,
            InventoryCatalogReader catalogReader,
            EventPublisher eventPublisher,
            RequestHasher requestHasher,
            ObjectMapper objectMapper,
            OrderProperties props,
            MeterRegistry meterRegistry
    ) {
        this.orderRepository = orderRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.catalogReader = catalogReader;
        this.eventPublisher = eventPublisher;
        this.requestHasher = requestHasher;
        this.objectMapper = objectMapper;
        this.props = props;
        this.ordersCreatedCounter = meterRegistry.counter("eventflow.orders.created");
        this.idempotencyReplayCounter = meterRegistry.counter("eventflow.orders.idempotency.replayed");
    }

    public CreateOrderResult createOrder(
            CreateOrderRequest request,
            String idempotencyKey,
            String correlationId
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key header must be non-blank and at most 128 characters"
            );
        }

        String trimmedKey = idempotencyKey.trim();
        String requestHash = requestHasher.hash(request);
        Instant now = Instant.now();
        long nowEpoch = now.getEpochSecond();
        String orderId = "ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        IdempotencyRecord claim = new IdempotencyRecord(
                trimmedKey,
                requestHash,
                IdempotencyStatus.IN_PROGRESS,
                orderId,
                null,
                null,
                nowEpoch + props.idempotency().leaseSeconds(),
                now.plus(props.idempotency().ttlHours(), ChronoUnit.HOURS).getEpochSecond(),
                now.toString()
        );

        boolean acquired = idempotencyRepository.tryAcquire(claim, nowEpoch);
        if (!acquired) {
            return handleExistingIdempotencyKey(trimmedKey, requestHash, nowEpoch);
        }

        MDC.put("orderId", orderId);
        try {
            List<OrderItem> resolvedItems = resolveAndPriceItems(request.items());
            long totalAmountCents = resolvedItems.stream()
                    .mapToLong(OrderItem::lineTotalCents)
                    .sum();
            String currency = "USD";

            Order order = new Order(
                    orderId,
                    request.customerId().trim(),
                    Order.ENTITY_TYPE_ORDER,
                    OrderStatus.PENDING,
                    resolvedItems,
                    totalAmountCents,
                    currency,
                    trimmedKey,
                    correlationId,
                    null,
                    null,
                    now,
                    now,
                    1L
            );

            orderRepository.saveNewOrder(order);

            String eventId = UUID.randomUUID().toString();
            MDC.put("eventId", eventId);
            DomainEvent createdEvent = new DomainEvent(
                    eventId,
                    "OrderCreated",
                    orderId,
                    correlationId,
                    now,
                    DomainEvent.CURRENT_SCHEMA_VERSION,
                    Map.of(
                            "orderId", orderId,
                            "customerId", order.customerId(),
                            "items", resolvedItems.stream().map(i -> Map.of(
                                    "sku", i.sku(),
                                    "productName", i.productName(),
                                    "quantity", i.quantity(),
                                    "unitPriceCents", i.unitPriceCents()
                            )).toList(),
                            "totalAmountCents", totalAmountCents,
                            "currency", currency
                    )
            );
            // Trade-off note: In Order Service (DynamoDB), we persist OrdersTable then publish to SNS.
            // If SNS publish fails transiently, the idempotency record is marked FAILED so callers
            // know immediately. In Phase 3 (Payment Service on PostgreSQL), we implement the full
            // Transactional Outbox pattern to guarantee atomic DB + event commit.
            eventPublisher.publish(createdEvent);

            OrderResponse response = OrderResponse.from(order);
            String responseJson = objectMapper.writeValueAsString(response);
            idempotencyRepository.markCompleted(trimmedKey, HttpStatus.CREATED.value(), responseJson);

            ordersCreatedCounter.increment();
            log.info("Order created orderId={} customerId={} totalAmountCents={} itemCount={} correlationId={}",
                    orderId, order.customerId(), totalAmountCents, resolvedItems.size(), correlationId);

            return new CreateOrderResult(response, false, HttpStatus.CREATED.value());
        } catch (ApiException ex) {
            idempotencyRepository.markFailed(trimmedKey, ex.getStatus().value(), ex.getMessage());
            throw ex;
        } catch (Exception ex) {
            idempotencyRepository.markFailed(
                    trimmedKey,
                    HttpStatus.INTERNAL_SERVER_ERROR.value(),
                    "Order creation failed"
            );
            throw new IllegalStateException("Failed to create order " + orderId, ex);
        } finally {
            MDC.remove("orderId");
            MDC.remove("eventId");
        }
    }

    public OrderResponse getOrder(String orderId) {
        return orderRepository.findById(orderId)
                .map(OrderResponse::from)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    public OrderListResponse listOrders(OrderStatus status, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 100));
        List<Order> orders = (status != null)
                ? orderRepository.findByStatus(status, boundedLimit)
                : orderRepository.findRecentOrders(boundedLimit);
        List<OrderResponse> responses = orders.stream().map(OrderResponse::from).toList();
        return new OrderListResponse(responses, responses.size(), null);
    }

    public OrderStatsResponse getStats() {
        long pending = orderRepository.countByStatus(OrderStatus.PENDING);
        long reserved = orderRepository.countByStatus(OrderStatus.RESERVED);
        long paid = orderRepository.countByStatus(OrderStatus.PAID);
        long failed = orderRepository.countByStatus(OrderStatus.FAILED);
        return new OrderStatsResponse(pending + reserved + paid + failed, pending, reserved, paid, failed);
    }

    /**
     * Applies downstream Saga lifecycle events using the monotonic OrderStatus state machine.
     * Duplicate or delayed events that would regress a terminal state (PAID/FAILED) are safely ignored.
     */
    public void applyLifecycleEvent(DomainEvent event) {
        String orderId = event.aggregateId();
        Map<String, Object> payload = event.payload() != null ? event.payload() : Map.of();

        Order current = orderRepository.findById(orderId).orElse(null);
        if (current == null) {
            log.warn("Received {} for unknown orderId={} eventId={}",
                    event.eventType(), orderId, event.eventId());
            return;
        }

        OrderStatus target = switch (event.eventType()) {
            case "InventoryReserved" -> OrderStatus.RESERVED;
            case "InventoryReservationFailed" -> OrderStatus.FAILED;
            case "PaymentSucceeded" -> OrderStatus.PAID;
            case "PaymentFailed" -> OrderStatus.FAILED;
            default -> {
                log.debug("Ignoring unrelated eventType={} for orderId={}", event.eventType(), orderId);
                yield null;
            }
        };

        if (target == null) {
            return;
        }

        if (current.status().isTerminal()) {
            log.info("Skipping {} for orderId={} because order is already in terminal state={}",
                    event.eventType(), orderId, current.status());
            return;
        }

        if (!current.status().canTransitionTo(target)) {
            log.info("Skipping invalid transition {} -> {} for orderId={} eventType={}",
                    current.status(), target, orderId, event.eventType());
            return;
        }

        String paymentRef = payload.get("transactionRef") != null
                ? String.valueOf(payload.get("transactionRef"))
                : null;
        String failureReason = payload.get("reason") != null
                ? String.valueOf(payload.get("reason"))
                : null;

        boolean updated = orderRepository.transitionStatus(
                orderId,
                current.status(),
                target,
                paymentRef,
                failureReason
        );

        if (updated) {
            log.info("Order status transitioned orderId={} {} -> {} eventType={} eventId={}",
                    orderId, current.status(), target, event.eventType(), event.eventId());
        } else {
            log.info("Concurrent transition already updated orderId={} away from {}; skipping {}",
                    orderId, current.status(), event.eventType());
        }
    }

    private CreateOrderResult handleExistingIdempotencyKey(
            String idempotencyKey,
            String requestHash,
            long nowEpoch
    ) {
        IdempotencyRecord existing = idempotencyRepository.findByKey(idempotencyKey)
                .orElseThrow(() -> new IdempotencyKeyConflictException(
                        HttpStatus.CONFLICT,
                        "IDEMPOTENCY_RETRY",
                        "Concurrent request detected for Idempotency-Key; please retry."
                ));

        if (!existing.requestHash().equals(requestHash)) {
            throw new IdempotencyKeyConflictException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "IDEMPOTENCY_KEY_PAYLOAD_MISMATCH",
                    "Idempotency-Key was already used with a different request payload."
            );
        }

        if (existing.status() == IdempotencyStatus.IN_PROGRESS && !existing.isExpired(nowEpoch)) {
            throw new IdempotencyKeyConflictException(
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_REQUEST_IN_PROGRESS",
                    "A request with this Idempotency-Key is currently being processed. Retry shortly."
            );
        }

        if (existing.status() == IdempotencyStatus.COMPLETED && existing.responseBody() != null) {
            try {
                OrderResponse cached = objectMapper.readValue(existing.responseBody(), OrderResponse.class);
                idempotencyReplayCounter.increment();
                log.info("Replayed idempotent order response orderId={} idempotencyKey={}",
                        cached.orderId(), idempotencyKey);
                int statusCode = existing.responseStatusCode() != null
                        ? existing.responseStatusCode()
                        : HttpStatus.OK.value();
                return new CreateOrderResult(cached, true, statusCode);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to deserialize cached idempotency response", e);
            }
        }

        if (existing.status() == IdempotencyStatus.FAILED) {
            int code = existing.responseStatusCode() != null ? existing.responseStatusCode() : 400;
            HttpStatus status = HttpStatus.resolve(code);
            throw new ApiException(
                    status != null ? status : HttpStatus.BAD_REQUEST,
                    "PREVIOUS_ATTEMPT_FAILED",
                    existing.responseBody() != null ? existing.responseBody() : "Previous attempt with this key failed."
            );
        }

        throw new IdempotencyKeyConflictException(
                HttpStatus.CONFLICT,
                "IDEMPOTENCY_RETRY",
                "Please retry with the same or a new Idempotency-Key."
        );
    }

    private List<OrderItem> resolveAndPriceItems(List<OrderItemRequest> requests) {
        // Merge duplicate SKUs cleanly in request order
        Map<String, Integer> aggregated = new LinkedHashMap<>();
        for (OrderItemRequest req : requests) {
            String sku = req.sku().trim();
            aggregated.merge(sku, req.quantity(), Integer::sum);
        }

        List<OrderItem> resolved = new ArrayList<>(aggregated.size());
        for (Map.Entry<String, Integer> entry : aggregated.entrySet()) {
            String sku = entry.getKey();
            int qty = entry.getValue();
            CatalogItem product = catalogReader.findBySku(sku)
                    .orElseThrow(() -> new ApiException(
                            HttpStatus.BAD_REQUEST,
                            "INVALID_SKU",
                            "Unknown product SKU: " + sku
                    ));
            long lineTotal = Math.multiplyExact(product.priceCents(), qty);
            resolved.add(new OrderItem(sku, product.productName(), qty, product.priceCents(), lineTotal));
        }
        return resolved;
    }
}
