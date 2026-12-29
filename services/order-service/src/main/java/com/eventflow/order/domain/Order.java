package com.eventflow.order.domain;

import java.time.Instant;
import java.util.List;

public record Order(
        String orderId,
        String customerId,
        String entityType,
        OrderStatus status,
        List<OrderItem> items,
        long totalAmountCents,
        String currency,
        String idempotencyKey,
        String correlationId,
        String failureReason,
        String paymentReference,
        Instant createdAt,
        Instant updatedAt,
        long version
) {
    public static final String ENTITY_TYPE_ORDER = "ORDER";
}
