package com.eventflow.order.dto;

import com.eventflow.order.domain.Order;
import com.eventflow.order.domain.OrderStatus;
import java.time.Instant;
import java.util.List;

public record OrderResponse(
        String orderId,
        String customerId,
        OrderStatus status,
        List<OrderItemResponse> items,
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
    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.orderId(),
                order.customerId(),
                order.status(),
                order.items().stream().map(OrderItemResponse::from).toList(),
                order.totalAmountCents(),
                order.currency(),
                order.idempotencyKey(),
                order.correlationId(),
                order.failureReason(),
                order.paymentReference(),
                order.createdAt(),
                order.updatedAt(),
                order.version()
        );
    }
}
