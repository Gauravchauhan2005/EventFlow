package com.eventflow.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "payment_attempts")
public class PaymentAttemptEntity {

    @Id
    private UUID id;

    @Column(name = "payment_id", nullable = false)
    private UUID paymentId;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_payload", columnDefinition = "jsonb")
    private String requestPayload;

    @Column(name = "response_code", length = 64)
    private String responseCode;

    @Column(name = "response_message")
    private String responseMessage;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Column(name = "outcome", nullable = false, length = 32)
    private String outcome;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PaymentAttemptEntity() {}

    public PaymentAttemptEntity(
            UUID id,
            UUID paymentId,
            int attemptNumber,
            String requestPayload,
            String responseCode,
            String responseMessage,
            Integer latencyMs,
            String outcome,
            Instant createdAt
    ) {
        this.id = id;
        this.paymentId = paymentId;
        this.attemptNumber = attemptNumber;
        this.requestPayload = requestPayload;
        this.responseCode = responseCode;
        this.responseMessage = responseMessage;
        this.latencyMs = latencyMs;
        this.outcome = outcome;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getPaymentId() { return paymentId; }
    public int getAttemptNumber() { return attemptNumber; }
    public String getRequestPayload() { return requestPayload; }
    public String getResponseCode() { return responseCode; }
    public String getResponseMessage() { return responseMessage; }
    public Integer getLatencyMs() { return latencyMs; }
    public String getOutcome() { return outcome; }
    public Instant getCreatedAt() { return createdAt; }
}
