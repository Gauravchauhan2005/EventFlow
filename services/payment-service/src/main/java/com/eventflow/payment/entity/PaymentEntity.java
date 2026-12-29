package com.eventflow.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payments")
public class PaymentEntity {

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false, unique = true, length = 64)
    private String orderId;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 128)
    private String idempotencyKey;

    @Column(name = "transaction_ref", nullable = false, unique = true, length = 128)
    private String transactionRef;

    @Column(name = "customer_id", nullable = false, length = 64)
    private String customerId;

    @Column(name = "amount_cents", nullable = false)
    private long amountCents;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "gateway_provider", nullable = false, length = 64)
    private String gatewayProvider;

    @Column(name = "gateway_reference", length = 128)
    private String gatewayReference;

    @Column(name = "failure_code", length = 64)
    private String failureCode;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "correlation_id", length = 128)
    private String correlationId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentEntity() {}

    public PaymentEntity(
            UUID id,
            String orderId,
            String idempotencyKey,
            String transactionRef,
            String customerId,
            long amountCents,
            String currency,
            String status,
            int attemptCount,
            String gatewayProvider,
            String gatewayReference,
            String failureCode,
            String failureReason,
            String correlationId,
            Instant createdAt,
            Instant updatedAt
    ) {
        this.id = id;
        this.orderId = orderId;
        this.idempotencyKey = idempotencyKey;
        this.transactionRef = transactionRef;
        this.customerId = customerId;
        this.amountCents = amountCents;
        this.currency = currency;
        this.status = status;
        this.attemptCount = attemptCount;
        this.gatewayProvider = gatewayProvider;
        this.gatewayReference = gatewayReference;
        this.failureCode = failureCode;
        this.failureReason = failureReason;
        this.correlationId = correlationId;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public UUID getId() { return id; }
    public String getOrderId() { return orderId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getTransactionRef() { return transactionRef; }
    public String getCustomerId() { return customerId; }
    public long getAmountCents() { return amountCents; }
    public String getCurrency() { return currency; }
    public String getStatus() { return status; }
    public int getAttemptCount() { return attemptCount; }
    public String getGatewayProvider() { return gatewayProvider; }
    public String getGatewayReference() { return gatewayReference; }
    public String getFailureCode() { return failureCode; }
    public String getFailureReason() { return failureReason; }
    public String getCorrelationId() { return correlationId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
