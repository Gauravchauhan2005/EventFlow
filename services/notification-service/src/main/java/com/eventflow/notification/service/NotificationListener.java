package com.eventflow.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.awspring.cloud.sqs.annotation.SqsListener;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import com.eventflow.notification.config.NotificationProperties;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

@Component
public class NotificationListener {

    public record NotificationRecord(
            String notificationId,
            String orderId,
            String customerId,
            String eventType,
            String channel,
            String message,
            String correlationId,
            Instant sentAt
    ) {}

    private static final Logger log = LoggerFactory.getLogger(NotificationListener.class);
    private static final String CONSUMER_NAME = "notification-worker";
    private static final int MAX_RECORDS = 200;

    private final ObjectMapper objectMapper;
    private final DynamoDbClient dynamoDb;
    private final NotificationProperties props;
    private final Deque<NotificationRecord> records = new ConcurrentLinkedDeque<>();

    public NotificationListener(
            ObjectMapper objectMapper,
            DynamoDbClient dynamoDb,
            NotificationProperties props
    ) {
        this.objectMapper = objectMapper;
        this.dynamoDb = dynamoDb;
        this.props = props;
    }

    @SqsListener("${eventflow.messaging.notification-queue-name}")
    public void onMessage(String rawBody) throws Exception {
        JsonNode root = objectMapper.readTree(rawBody);
        String eventId = root.path("eventId").asText("");
        String eventType = root.path("eventType").asText("");
        String orderId = root.path("aggregateId").asText("");
        String correlationId = root.path("correlationId").asText("");
        JsonNode payload = root.path("payload");
        String customerId = payload.path("customerId").asText("guest");

        MDC.put("correlationId", correlationId);
        MDC.put("eventId", eventId);
        MDC.put("orderId", orderId);
        try {
            if (!markProcessedIfAbsent(eventId, eventType, correlationId)) {
                log.info("Duplicate terminal event ignored eventId={} eventType={}", eventId, eventType);
                return;
            }

            String message = switch (eventType) {
                case "PaymentSucceeded" -> "Order " + orderId + " confirmed! Payment "
                        + payload.path("transactionRef").asText("") + " succeeded.";
                case "PaymentFailed" -> "Order " + orderId + " could not be charged ("
                        + payload.path("reason").asText("payment declined") + "). Reserved items have been released.";
                case "InventoryReservationFailed" -> "Order " + orderId + " could not be fulfilled: "
                        + payload.path("reason").asText("out of stock") + ".";
                default -> "Update for order " + orderId + ": " + eventType;
            };

            var record = new NotificationRecord(
                    "NTF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                    orderId,
                    customerId,
                    eventType,
                    "EMAIL_SIMULATED",
                    message,
                    correlationId,
                    Instant.now()
            );
            records.addFirst(record);
            while (records.size() > MAX_RECORDS) {
                records.removeLast();
            }
            log.info("Customer notification recorded id={} orderId={} customerId={} eventType={} msg='{}'",
                    record.notificationId(), orderId, customerId, eventType, message);
        } finally {
            MDC.clear();
        }
    }

    public List<NotificationRecord> getRecent() {
        return List.copyOf(records);
    }

    public List<NotificationRecord> getByOrderId(String orderId) {
        return records.stream().filter(r -> orderId.equals(r.orderId())).toList();
    }

    private boolean markProcessedIfAbsent(String eventId, String eventType, String correlationId) {
        long expiresAt = Instant.now().plus(props.messaging().processedEventTtlDays(), ChronoUnit.DAYS).getEpochSecond();
        try {
            dynamoDb.putItem(PutItemRequest.builder()
                    .tableName(props.dynamodb().processedEventsTable())
                    .item(Map.of(
                            "consumerEventKey", AttributeValue.builder().s(CONSUMER_NAME + "#" + eventId).build(),
                            "consumerName", AttributeValue.builder().s(CONSUMER_NAME).build(),
                            "eventId", AttributeValue.builder().s(eventId).build(),
                            "eventType", AttributeValue.builder().s(eventType).build(),
                            "correlationId", AttributeValue.builder().s(correlationId).build(),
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
