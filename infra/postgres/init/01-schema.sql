-- ==============================================================================
-- EventFlow - PostgreSQL 15 Payment Ledger Schema
-- Executed automatically on first database initialization by docker-entrypoint.
-- ==============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ------------------------------------------------------------------------------
-- Utility trigger function to keep updated_at accurate on row updates
-- ------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION set_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = NOW();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- ------------------------------------------------------------------------------
-- 1. payments (Core Payment Ledger)
--    Invariants enforced at the database layer (never trust app logic alone):
--      - UNIQUE (order_id): an order can have at most ONE payment ledger row.
--      - UNIQUE (idempotency_key): prevents duplicate payment requests.
--      - UNIQUE (transaction_ref): unique reference sent to payment gateway.
--      - CHECK (amount_cents > 0): integer cents only, zero float rounding bugs.
-- ------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS payments (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id           VARCHAR(64)  NOT NULL,
    idempotency_key    VARCHAR(128) NOT NULL,
    transaction_ref    VARCHAR(128) NOT NULL,
    customer_id        VARCHAR(64)  NOT NULL DEFAULT 'guest',
    amount_cents       BIGINT       NOT NULL CHECK (amount_cents > 0),
    currency           VARCHAR(3)   NOT NULL DEFAULT 'USD' CHECK (char_length(currency) = 3),
    status             VARCHAR(32)  NOT NULL CHECK (
        status IN (
            'PENDING',
            'PROCESSING',
            'SUCCEEDED',
            'FAILED_RETRYABLE',
            'FAILED_PERMANENT',
            'REFUNDED'
        )
    ),
    attempt_count      INT          NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    gateway_provider   VARCHAR(64)  NOT NULL DEFAULT 'SIMULATED_PAY',
    gateway_reference  VARCHAR(128),
    failure_code       VARCHAR(64),
    failure_reason     TEXT,
    correlation_id     VARCHAR(128),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_payments_order_id UNIQUE (order_id),
    CONSTRAINT uq_payments_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT uq_payments_transaction_ref UNIQUE (transaction_ref)
);

CREATE INDEX IF NOT EXISTS idx_payments_status_created_at
    ON payments (status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_payments_correlation_id
    ON payments (correlation_id);

DROP TRIGGER IF EXISTS trg_payments_updated_at ON payments;
CREATE TRIGGER trg_payments_updated_at
    BEFORE UPDATE ON payments
    FOR EACH ROW
    EXECUTE FUNCTION set_updated_at();

-- ------------------------------------------------------------------------------
-- 2. payment_attempts (Immutable Audit Log of Every Gateway Call & Retry)
-- ------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS payment_attempts (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id       UUID        NOT NULL REFERENCES payments(id) ON DELETE CASCADE,
    attempt_number   INT         NOT NULL CHECK (attempt_number > 0),
    request_payload  JSONB,
    response_code    VARCHAR(64),
    response_message TEXT,
    latency_ms       INT         CHECK (latency_ms IS NULL OR latency_ms >= 0),
    outcome          VARCHAR(32) NOT NULL CHECK (
        outcome IN ('SUCCEEDED', 'TIMEOUT', 'RETRYABLE_ERROR', 'PERMANENT_ERROR')
    ),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_payment_attempts_number UNIQUE (payment_id, attempt_number)
);

CREATE INDEX IF NOT EXISTS idx_payment_attempts_payment_id
    ON payment_attempts (payment_id, attempt_number);

-- ------------------------------------------------------------------------------
-- 3. processed_events (Transactional Inbox Pattern)
--    Inserted INSIDE the SAME ACID transaction as the payment state update
--    to guarantee idempotent SQS consumption under at-least-once delivery.
-- ------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS processed_events (
    consumer_name  VARCHAR(64)  NOT NULL,
    event_id       VARCHAR(128) NOT NULL,
    event_type     VARCHAR(64)  NOT NULL,
    correlation_id VARCHAR(128),
    processed_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    PRIMARY KEY (consumer_name, event_id)
);

CREATE INDEX IF NOT EXISTS idx_processed_events_processed_at
    ON processed_events (processed_at);

-- ------------------------------------------------------------------------------
-- 4. outbox_events (Transactional Outbox Pattern)
--    Guarantees atomic commit of payment state + domain event intent in Postgres.
--    A background relay worker polls status = 'PENDING' (partial index keeps it fast)
--    and publishes to SNS, marking rows PUBLISHED on success.
-- ------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS outbox_events (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type  VARCHAR(64)  NOT NULL,
    aggregate_id    VARCHAR(64)  NOT NULL,
    event_type      VARCHAR(64)  NOT NULL,
    event_id        VARCHAR(128) NOT NULL,
    correlation_id  VARCHAR(128),
    payload         JSONB        NOT NULL,
    status          VARCHAR(24)  NOT NULL DEFAULT 'PENDING' CHECK (
        status IN ('PENDING', 'PUBLISHED', 'FAILED')
    ),
    retry_count     INT          NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    last_error      TEXT,
    next_attempt_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    published_at    TIMESTAMPTZ,

    CONSTRAINT uq_outbox_event_id UNIQUE (event_id)
);

-- Partial index covers only unpublished rows, keeping poller latency constant
-- even as historical PUBLISHED rows grow into the millions.
CREATE INDEX IF NOT EXISTS idx_outbox_pending_relay
    ON outbox_events (next_attempt_at, created_at)
    WHERE status = 'PENDING';
