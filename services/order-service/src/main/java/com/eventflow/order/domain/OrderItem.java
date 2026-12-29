package com.eventflow.order.domain;

public record OrderItem(
        String sku,
        String productName,
        int quantity,
        long unitPriceCents,
        long lineTotalCents
) {}
