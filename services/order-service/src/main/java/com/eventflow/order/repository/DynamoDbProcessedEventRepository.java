package com.eventflow.order.repository;

import com.eventflow.order.config.OrderProperties;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

@Repository
public class DynamoDbProcessedEventRepository implements ProcessedEventRepository {

    private final DynamoDbClient dynamoDb;
    private final String tableName;
    private final int ttlDays;

    public DynamoDbProcessedEventRepository(DynamoDbClient dynamoDb, OrderProperties props) {
        this.dynamoDb = dynamoDb;
        this.tableName = props.dynamodb().processedEventsTable();
        this.ttlDays = props.messaging().processedEventTtlDays();
    }

    @Override
    public boolean markProcessedIfAbsent(
            String consumerName,
            String eventId,
            String eventType,
            String correlationId
    ) {
        long expiresAt = Instant.now().plus(ttlDays, ChronoUnit.DAYS).getEpochSecond();
        String key = consumerName + "#" + eventId;
        try {
            dynamoDb.putItem(PutItemRequest.builder()
                    .tableName(tableName)
                    .item(Map.of(
                            "consumerEventKey", AttributeValue.builder().s(key).build(),
                            "consumerName", AttributeValue.builder().s(consumerName).build(),
                            "eventId", AttributeValue.builder().s(eventId).build(),
                            "eventType", AttributeValue.builder().s(eventType).build(),
                            "correlationId", AttributeValue.builder().s(correlationId != null ? correlationId : "").build(),
                            "processedAt", AttributeValue.builder().s(Instant.now().toString()).build(),
                            "expiresAt", AttributeValue.builder().n(Long.toString(expiresAt)).build()
                    ))
                    .conditionExpression("attribute_not_exists(consumerEventKey)")
                    .build());
            return true;
        } catch (ConditionalCheckFailedException ex) {
            return false;
        }
    }
}
