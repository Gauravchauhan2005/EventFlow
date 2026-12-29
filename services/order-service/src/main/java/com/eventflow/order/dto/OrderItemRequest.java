package com.eventflow.order.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record OrderItemRequest(
        @NotBlank(message = "SKU is required")
        @Size(max = 64, message = "SKU must not exceed 64 characters")
        String sku,

        @Min(value = 1, message = "Quantity must be at least 1")
        @Max(value = 100, message = "Quantity per item must not exceed 100")
        int quantity
) {}
