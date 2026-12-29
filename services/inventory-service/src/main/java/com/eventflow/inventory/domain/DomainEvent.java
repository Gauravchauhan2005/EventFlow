package com.eventflow.inventory.domain;

import java.time.Instant;
import java.util.Map;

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
