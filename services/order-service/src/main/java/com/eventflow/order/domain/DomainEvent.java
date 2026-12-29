package com.eventflow.order.domain;

import java.time.Instant;
import java.util.Map;

/**
 * Canonical EventFlow event envelope published to SNS and consumed from SQS.
 * Every event carries eventId (for inbox deduplication) and correlationId (for distributed tracing).
 */
public record DomainEvent(
        String eventId,
        String eventType,
        String aggregateId,
        String correlationId,
        Instant occurredAt,
        int schemaVersion,
        Map<String, Object> payload
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
}
