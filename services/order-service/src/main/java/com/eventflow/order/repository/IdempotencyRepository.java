package com.eventflow.order.repository;

import com.eventflow.order.domain.IdempotencyRecord;
import java.util.Optional;

public interface IdempotencyRepository {

    /**
     * Atomically claims an idempotency key for execution if:
     *   - it does not exist, OR
     *   - its TTL has elapsed (even if DynamoDB async TTL hasn't deleted it yet), OR
     *   - it is stuck IN_PROGRESS beyond its lease timeout (crashed caller recovery).
     *
     * @return true if this caller won the atomic lock, false if a record already owns the key.
     */
    boolean tryAcquire(IdempotencyRecord record, long nowEpochSeconds);

    Optional<IdempotencyRecord> findByKey(String idempotencyKey);

    void markCompleted(String idempotencyKey, int responseStatusCode, String responseBody);

    void markFailed(String idempotencyKey, int responseStatusCode, String responseBody);
}
