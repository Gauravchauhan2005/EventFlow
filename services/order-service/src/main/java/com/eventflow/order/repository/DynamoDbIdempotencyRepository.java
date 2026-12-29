package com.eventflow.order.repository;

import com.eventflow.order.config.OrderProperties;
import com.eventflow.order.domain.IdempotencyRecord;
import com.eventflow.order.domain.IdempotencyStatus;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

@Repository
public class DynamoDbIdempotencyRepository implements IdempotencyRepository {

    private final DynamoDbClient dynamoDb;
    private final String tableName;

    public DynamoDbIdempotencyRepository(DynamoDbClient dynamoDb, OrderProperties props) {
        this.dynamoDb = dynamoDb;
        this.tableName = props.dynamodb().idempotencyTable();
    }

    @Override
    public boolean tryAcquire(IdempotencyRecord record, long nowEpochSeconds) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put("idempotencyKey", s(record.idempotencyKey()));
        item.put("requestHash", s(record.requestHash()));
        item.put("status", s(record.status().name()));
        item.put("orderId", s(record.orderId()));
        item.put("leaseExpiresAt", n(record.leaseExpiresAt()));
        item.put("expiresAt", n(record.expiresAt()));
        item.put("createdAt", s(record.createdAt()));

        // Accounts for BOTH concurrent callers AND DynamoDB's asynchronous TTL deletion lag:
        // even if an expired row is still physically present, expiresAt <= :now allows safe overwrite.
        String condition = "attribute_not_exists(idempotencyKey) "
                + "OR expiresAt <= :now "
                + "OR (#status = :inProgress AND leaseExpiresAt <= :now)";

        try {
            dynamoDb.putItem(PutItemRequest.builder()
                    .tableName(tableName)
                    .item(item)
                    .conditionExpression(condition)
                    .expressionAttributeNames(Map.of("#status", "status"))
                    .expressionAttributeValues(Map.of(
                            ":now", n(nowEpochSeconds),
                            ":inProgress", s(IdempotencyStatus.IN_PROGRESS.name())
                    ))
                    .build());
            return true;
        } catch (ConditionalCheckFailedException ex) {
            return false;
        }
    }

    @Override
    public Optional<IdempotencyRecord> findByKey(String idempotencyKey) {
        var resp = dynamoDb.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("idempotencyKey", s(idempotencyKey)))
                .consistentRead(true)
                .build());
        if (!resp.hasItem() || resp.item().isEmpty()) {
            return Optional.empty();
        }
        Map<String, AttributeValue> item = resp.item();
        return Optional.of(new IdempotencyRecord(
                item.get("idempotencyKey").s(),
                item.get("requestHash").s(),
                IdempotencyStatus.valueOf(item.get("status").s()),
                item.containsKey("orderId") ? item.get("orderId").s() : null,
                item.containsKey("responseStatusCode") ? Integer.parseInt(item.get("responseStatusCode").n()) : null,
                item.containsKey("responseBody") ? item.get("responseBody").s() : null,
                item.containsKey("leaseExpiresAt") ? Long.parseLong(item.get("leaseExpiresAt").n()) : 0L,
                item.containsKey("expiresAt") ? Long.parseLong(item.get("expiresAt").n()) : 0L,
                item.containsKey("createdAt") ? item.get("createdAt").s() : ""
        ));
    }

    @Override
    public void markCompleted(String idempotencyKey, int responseStatusCode, String responseBody) {
        updateOutcome(idempotencyKey, IdempotencyStatus.COMPLETED, responseStatusCode, responseBody);
    }

    @Override
    public void markFailed(String idempotencyKey, int responseStatusCode, String responseBody) {
        updateOutcome(idempotencyKey, IdempotencyStatus.FAILED, responseStatusCode, responseBody);
    }

    private void updateOutcome(
            String idempotencyKey,
            IdempotencyStatus status,
            int responseStatusCode,
            String responseBody
    ) {
        dynamoDb.updateItem(UpdateItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("idempotencyKey", s(idempotencyKey)))
                .updateExpression("SET #status = :status, responseStatusCode = :code, responseBody = :body")
                .expressionAttributeNames(Map.of("#status", "status"))
                .expressionAttributeValues(Map.of(
                        ":status", s(status.name()),
                        ":code", n(responseStatusCode),
                        ":body", s(responseBody)
                ))
                .build());
    }

    private static AttributeValue s(String value) {
        return AttributeValue.builder().s(value).build();
    }

    private static AttributeValue n(long value) {
        return AttributeValue.builder().n(Long.toString(value)).build();
    }
}
