package com.eventflow.order.dto;

public record OrderStatsResponse(
        long totalOrders,
        long pendingOrders,
        long reservedOrders,
        long paidOrders,
        long failedOrders
) {}
