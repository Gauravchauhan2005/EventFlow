package com.eventflow.inventory.domain;

import java.time.Instant;
import java.util.List;

public record InventoryReservation(
        String orderId,
        String status,
        List<ReservationLineItem> items,
        String correlationId,
        Instant createdAt,
        Instant releasedAt
) {}
