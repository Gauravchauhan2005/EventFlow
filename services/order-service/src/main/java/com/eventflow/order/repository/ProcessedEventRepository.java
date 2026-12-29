package com.eventflow.order.repository;

public interface ProcessedEventRepository {
    /**
     * Atomically records an event as processed for a given consumer (Inbox Pattern).
     *
     * @return true if this is the first time processing this event, false if duplicate.
     */
    boolean markProcessedIfAbsent(String consumerName, String eventId, String eventType, String correlationId);
}
