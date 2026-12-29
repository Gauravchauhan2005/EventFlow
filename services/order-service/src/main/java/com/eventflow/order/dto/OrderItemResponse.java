package com.eventflow.order.dto;

import com.eventflow.order.domain.OrderItem;

public record OrderItemResponse(
        String sku,
        String productName,
        int quantity,
        long unitPriceCents,
        long lineTotalCents
) {
    public static OrderItemResponse from(OrderItem item) {
        return new OrderItemResponse(
                item.sku(),
                item.productName(),
                item.quantity(),
                item.unitPriceCents(),
                item.lineTotalCents()
        );
    }
}
