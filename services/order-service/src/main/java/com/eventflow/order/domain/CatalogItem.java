package com.eventflow.order.domain;

public record CatalogItem(
        String sku,
        String productName,
        String category,
        String description,
        long priceCents,
        String currency,
        int availableQty,
        int reservedQty
) {}
