package com.eventflow.inventory.domain;

import java.time.Instant;

public record InventoryItem(
        String sku,
        String productName,
        String category,
        String description,
        long priceCents,
        String currency,
        int availableQty,
        int reservedQty,
        long version,
        Instant updatedAt
) {}
