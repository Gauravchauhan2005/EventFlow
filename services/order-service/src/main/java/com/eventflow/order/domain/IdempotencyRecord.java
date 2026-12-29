package com.eventflow.order.domain;

public record IdempotencyRecord(
        String idempotencyKey,
        String requestHash,
        IdempotencyStatus status,
        String orderId,
        Integer responseStatusCode,
        String responseBody,
        long leaseExpiresAt,
        long expiresAt,
        String createdAt
) {
    public boolean isExpired(long nowEpochSeconds) {
        return expiresAt <= nowEpochSeconds;
    }
}
