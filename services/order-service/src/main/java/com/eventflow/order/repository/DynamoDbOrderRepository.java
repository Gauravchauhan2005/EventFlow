package com.eventflow.order.repository;

import com.eventflow.order.config.OrderProperties;
import com.eventflow.order.domain.Order;
import com.eventflow.order.domain.OrderItem;
import com.eventflow.order.domain.OrderStatus;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.Select;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

@Repository
public class DynamoDbOrderRepository implements OrderRepository {

    private static final String GSI_STATUS_CREATED_AT = "StatusCreatedAtIndex";
    private static final String GSI_ORDERS_BY_TIME = "OrdersByTimeIndex";
    private static final TypeReference<List<OrderItem>> ORDER_ITEMS_TYPE = new TypeReference<>() {};

    private final DynamoDbClient dynamoDb;
    private final String tableName;
    private final ObjectMapper objectMapper;

    public DynamoDbOrderRepository(
            DynamoDbClient dynamoDb,
            OrderProperties props,
            ObjectMapper objectMapper
    ) {
        this.dynamoDb = dynamoDb;
        this.tableName = props.dynamodb().ordersTable();
        this.objectMapper = objectMapper;
    }

    @Override
    public void saveNewOrder(Order order) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put("orderId", s(order.orderId()));
        item.put("customerId", s(order.customerId()));
        item.put("entityType", s(Order.ENTITY_TYPE_ORDER));
        item.put("status", s(order.status().name()));
        item.put("itemsJson", s(serializeItems(order.items())));
        item.put("totalAmountCents", n(order.totalAmountCents()));
        item.put("currency", s(order.currency()));
        item.put("idempotencyKey", s(order.idempotencyKey()));
        item.put("correlationId", s(order.correlationId()));
        item.put("createdAt", s(order.createdAt().toString()));
        item.put("updatedAt", s(order.updatedAt().toString()));
        item.put("version", n(order.version()));

        dynamoDb.putItem(PutItemRequest.builder()
                .tableName(tableName)
                .item(item)
                .conditionExpression("attribute_not_exists(orderId)")
                .build());
    }

    @Override
    public Optional<Order> findById(String orderId) {
        var response = dynamoDb.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("orderId", s(orderId)))
                .consistentRead(true)
                .build());
        if (!response.hasItem() || response.item().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(toDomain(response.item()));
    }

    @Override
    public List<Order> findRecentOrders(int limit) {
        QueryResponse response = dynamoDb.query(QueryRequest.builder()
                .tableName(tableName)
                .indexName(GSI_ORDERS_BY_TIME)
                .keyConditionExpression("entityType = :entityType")
                .expressionAttributeValues(Map.of(":entityType", s(Order.ENTITY_TYPE_ORDER)))
                .scanIndexForward(false)
                .limit(limit)
                .build());
        return response.items().stream().map(this::toDomain).toList();
    }

    @Override
    public List<Order> findByStatus(OrderStatus status, int limit) {
        QueryResponse response = dynamoDb.query(QueryRequest.builder()
                .tableName(tableName)
                .indexName(GSI_STATUS_CREATED_AT)
                .keyConditionExpression("#status = :status")
                .expressionAttributeNames(Map.of("#status", "status"))
                .expressionAttributeValues(Map.of(":status", s(status.name())))
                .scanIndexForward(false)
                .limit(limit)
                .build());
        return response.items().stream().map(this::toDomain).toList();
    }

    @Override
    public long countByStatus(OrderStatus status) {
        long total = 0;
        Map<String, AttributeValue> startKey = null;
        do {
            QueryRequest.Builder builder = QueryRequest.builder()
                    .tableName(tableName)
                    .indexName(GSI_STATUS_CREATED_AT)
                    .keyConditionExpression("#status = :status")
                    .expressionAttributeNames(Map.of("#status", "status"))
                    .expressionAttributeValues(Map.of(":status", s(status.name())))
                    .select(Select.COUNT);
            if (startKey != null && !startKey.isEmpty()) {
                builder.exclusiveStartKey(startKey);
            }
            QueryResponse resp = dynamoDb.query(builder.build());
            total += resp.count();
            startKey = resp.lastEvaluatedKey();
        } while (startKey != null && !startKey.isEmpty());
        return total;
    }

    @Override
    public boolean transitionStatus(
            String orderId,
            OrderStatus expectedCurrentStatus,
            OrderStatus newStatus,
            String paymentReference,
            String failureReason
    ) {
        Map<String, String> names = new HashMap<>();
        names.put("#status", "status");
        Map<String, AttributeValue> values = new HashMap<>();
        values.put(":expected", s(expectedCurrentStatus.name()));
        values.put(":newStatus", s(newStatus.name()));
        values.put(":now", s(Instant.now().toString()));
        values.put(":one", n(1L));

        StringBuilder expr = new StringBuilder(
                "SET #status = :newStatus, updatedAt = :now, version = version + :one");
        if (paymentReference != null && !paymentReference.isBlank()) {
            expr.append(", paymentReference = :payRef");
            values.put(":payRef", s(paymentReference));
        }
        if (failureReason != null && !failureReason.isBlank()) {
            expr.append(", failureReason = :reason");
            values.put(":reason", s(failureReason));
        }

        try {
            dynamoDb.updateItem(UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(Map.of("orderId", s(orderId)))
                    .updateExpression(expr.toString())
                    .conditionExpression("attribute_exists(orderId) AND #status = :expected")
                    .expressionAttributeNames(names)
                    .expressionAttributeValues(values)
                    .build());
            return true;
        } catch (ConditionalCheckFailedException ex) {
            return false;
        }
    }

    private Order toDomain(Map<String, AttributeValue> item) {
        return new Order(
                getStr(item, "orderId"),
                getStr(item, "customerId"),
                getStr(item, "entityType"),
                OrderStatus.valueOf(getStr(item, "status")),
                deserializeItems(getStr(item, "itemsJson")),
                Long.parseLong(item.get("totalAmountCents").n()),
                getStr(item, "currency"),
                getStr(item, "idempotencyKey"),
                getStr(item, "correlationId"),
                getOptionalStr(item, "failureReason"),
                getOptionalStr(item, "paymentReference"),
                Instant.parse(getStr(item, "createdAt")),
                Instant.parse(getStr(item, "updatedAt")),
                item.containsKey("version") ? Long.parseLong(item.get("version").n()) : 1L
        );
    }

    private String serializeItems(List<OrderItem> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize order items", e);
        }
    }

    private List<OrderItem> deserializeItems(String json) {
        try {
            return objectMapper.readValue(json, ORDER_ITEMS_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialize order items", e);
        }
    }

    private static AttributeValue s(String value) {
        return AttributeValue.builder().s(value).build();
    }

    private static AttributeValue n(long value) {
        return AttributeValue.builder().n(Long.toString(value)).build();
    }

    private static String getStr(Map<String, AttributeValue> item, String key) {
        AttributeValue v = item.get(key);
        return v != null ? v.s() : "";
    }

    private static String getOptionalStr(Map<String, AttributeValue> item, String key) {
        AttributeValue v = item.get(key);
        return (v != null && v.s() != null) ? v.s() : null;
    }
}
