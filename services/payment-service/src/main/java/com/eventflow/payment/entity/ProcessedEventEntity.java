package com.eventflow.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "processed_events")
public class ProcessedEventEntity {

    @Embeddable
    public static class Key implements Serializable {
        @Column(name = "consumer_name", nullable = false, length = 64)
        private String consumerName;

        @Column(name = "event_id", nullable = false, length = 128)
        private String eventId;

        protected Key() {}

        public Key(String consumerName, String eventId) {
            this.consumerName = consumerName;
            this.eventId = eventId;
        }

        public String getConsumerName() { return consumerName; }
        public String getEventId() { return eventId; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key k)) return false;
            return Objects.equals(consumerName, k.consumerName) && Objects.equals(eventId, k.eventId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(consumerName, eventId);
        }
    }

    @EmbeddedId
    private Key id;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected ProcessedEventEntity() {}

    public ProcessedEventEntity(String consumerName, String eventId, String eventType, String correlationId, Instant processedAt) {
        this.id = new Key(consumerName, eventId);
        this.eventType = eventType;
        this.correlationId = correlationId;
        this.processedAt = processedAt;
    }

    public Key getId() { return id; }
    public String getEventType() { return eventType; }
    public String getCorrelationId() { return correlationId; }
    public Instant getProcessedAt() { return processedAt; }
}
