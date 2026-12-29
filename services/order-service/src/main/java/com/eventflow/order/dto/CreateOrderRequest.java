package com.eventflow.order.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CreateOrderRequest(
        @NotBlank(message = "customerId is required")
        @Size(max = 64, message = "customerId must not exceed 64 characters")
        String customerId,

        @NotEmpty(message = "Order must contain at least one item")
        @Size(max = 20, message = "Order must not contain more than 20 line items")
        @Valid
        List<OrderItemRequest> items
) {}
