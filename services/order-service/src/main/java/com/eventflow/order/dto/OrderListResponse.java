package com.eventflow.order.dto;

import java.util.List;

public record OrderListResponse(
        List<OrderResponse> orders,
        int count,
        String nextCursor
) {}
