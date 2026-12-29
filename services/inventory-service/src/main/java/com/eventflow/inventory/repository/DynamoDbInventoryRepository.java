package com.eventflow.inventory.repository;

import com.eventflow.inventory.config.InventoryProperties;
import com.eventflow.inventory.domain.InventoryItem;
import com.eventflow.inventory.domain.InventoryReservation;
import com.eventflow.inventory.domain.ReservationLineItem;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.Put;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;
import software.amazon.awssdk.services.dynamodb.model.Update;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

@Repository
public class DynamoDbInventoryRepository {

    public enum ReserveOutcome {
        RESERVED,
        ALREADY_RESERVED,
        INSUFFICIENT_STOCK
    }

    public enum ReleaseOutcome {
        RELEASED,
        ALREADY_RELEASED_OR_NOT_FOUND
    }

    private static final TypeReference<List<ReservationLineItem>> LINE_ITEMS_TYPE = new TypeReference<>() {};

    private final DynamoDbClient dynamoDb;
    private final String inventoryTable;
    private final String reservationsTable;
    private final String processedEventsTable;
    private final int processedEventTtlDays;
    private final ObjectMapper objectMapper;

    public DynamoDbInventoryRepository(
            DynamoDbClient dynamoDb,
            InventoryProperties props,
            ObjectMapper objectMapper
    ) {
        this.dynamoDb = dynamoDb;
        this.inventoryTable = props.dynamodb().inventoryTable();
        this.reservationsTable = props.dynamodb().reservationsTable();
        this.processedEventsTable = props.dynamodb().processedEventsTable();
        this.processedEventTtlDays = props.messaging().processedEventTtlDays();
        this.objectMapper = objectMapper;
    }

    public List<InventoryItem> findAll() {
        var resp = dynamoDb.scan(ScanRequest.builder().tableName(inventoryTable).build());
        return resp.items().stream().map(this::toInventoryItem).toList();
    }

    public Optional<InventoryItem> findBySku(String sku) {
        var resp = dynamoDb.getItem(GetItemRequest.builder()
                .tableName(inventoryTable)
                .key(Map.of("sku", s(sku)))
                .consistentRead(true)
                .build());
        if (!resp.hasItem() || resp.item().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(toInventoryItem(resp.item()));
    }

    public Optional<InventoryReservation> findReservation(String orderId) {
        var resp = dynamoDb.getItem(GetItemRequest.builder()
                .tableName(reservationsTable)
                .key(Map.of("orderId", s(orderId)))
                .consistentRead(true)
                .build());
        if (!resp.hasItem() || resp.item().isEmpty()) {
            return Optional.empty();
        }
        Map<String, AttributeValue> item = resp.item();
        return Optional.of(new InventoryReservation(
                item.get("orderId").s(),
                item.get("status").s(),
                deserializeItems(item.get("itemsJson").s()),
                item.containsKey("correlationId") ? item.get("correlationId").s() : "",
                Instant.parse(item.get("createdAt").s()),
                item.containsKey("releasedAt") ? Instant.parse(item.get("releasedAt").s()) : null
        ));
    }

    /**
     * Atomically reserves ALL items in an order and records the reservation row
     * using DynamoDB TransactWriteItems:
     *   - Zero overselling: each SKU Update requires availableQty >= :qty
     *   - Zero partial reservation: if any SKU fails, entire transaction rolls back
     *   - Zero double reservation: reservation Put requires attribute_not_exists(orderId)
     */
    public ReserveOutcome reserveAtomically(
            String orderId,
            List<ReservationLineItem> items,
            String correlationId
    ) {
        Instant now = Instant.now();
        List<TransactWriteItem> txItems = new ArrayList<>(items.size() + 1);

        // Index 0: Reservation record guard
        txItems.add(TransactWriteItem.builder()
                .put(Put.builder()
                        .tableName(reservationsTable)
                        .item(Map.of(
                                "orderId", s(orderId),
                                "status", s("RESERVED"),
                                "itemsJson", s(serializeItems(items)),
                                "correlationId", s(correlationId != null ? correlationId : ""),
                                "createdAt", s(now.toString())
                        ))
                        .conditionExpression("attribute_not_exists(orderId)")
                        .build())
                .build());

        // Index 1..N: Conditional stock decrements
        for (ReservationLineItem line : items) {
            txItems.add(TransactWriteItem.builder()
                    .update(Update.builder()
                            .tableName(inventoryTable)
                            .key(Map.of("sku", s(line.sku())))
                            .updateExpression(
                                    "SET availableQty = availableQty - :qty, "
                                            + "reservedQty = reservedQty + :qty, "
                                            + "version = version + :one, "
                                            + "updatedAt = :now")
                            .conditionExpression("attribute_exists(sku) AND availableQty >= :qty")
                            .expressionAttributeValues(Map.of(
                                    ":qty", n(line.quantity()),
                                    ":one", n(1),
                                    ":now", s(now.toString())
                            ))
                            .build())
                    .build());
        }

        try {
            dynamoDb.transactWriteItems(TransactWriteItemsRequest.builder()
                    .transactItems(txItems)
                    .build());
            return ReserveOutcome.RESERVED;
        } catch (TransactionCanceledException ex) {
            List<CancellationReason> reasons = ex.cancellationReasons();
            if (reasons != null && !reasons.isEmpty()
                    && "ConditionalCheckFailed".equals(reasons.getFirst().code())) {
                return ReserveOutcome.ALREADY_RESERVED;
            }
            return ReserveOutcome.INSUFFICIENT_STOCK;
        }
    }

    /**
     * Idempotent compensating release on PaymentFailed.
     * TransactWriteItems transitions InventoryReservationsTable.status from RESERVED -> RELEASED
     * and returns stock to availableQty in one atomic commit. Duplicate PaymentFailed events
     * hit ConditionalCheckFailed on the reservation row and CANNOT double-release stock.
     */
    public ReleaseOutcome releaseReservationAtomically(String orderId) {
        Optional<InventoryReservation> existingOpt = findReservation(orderId);
        if (existingOpt.isEmpty()) {
            return ReleaseOutcome.ALREADY_RELEASED_OR_NOT_FOUND;
        }
        InventoryReservation existing = existingOpt.get();
        if (!"RESERVED".equals(existing.status())) {
            return ReleaseOutcome.ALREADY_RELEASED_OR_NOT_FOUND;
        }

        Instant now = Instant.now();
        List<TransactWriteItem> txItems = new ArrayList<>(existing.items().size() + 1);

        txItems.add(TransactWriteItem.builder()
                .update(Update.builder()
                        .tableName(reservationsTable)
                        .key(Map.of("orderId", s(orderId)))
                        .updateExpression("SET #status = :released, releasedAt = :now")
                        .conditionExpression("attribute_exists(orderId) AND #status = :reserved")
                        .expressionAttributeNames(Map.of("#status", "status"))
                        .expressionAttributeValues(Map.of(
                                ":reserved", s("RESERVED"),
                                ":released", s("RELEASED"),
                                ":now", s(now.toString())
                        ))
                        .build())
                .build());

        for (ReservationLineItem line : existing.items()) {
            txItems.add(TransactWriteItem.builder()
                    .update(Update.builder()
                            .tableName(inventoryTable)
                            .key(Map.of("sku", s(line.sku())))
                            .updateExpression(
                                    "SET availableQty = availableQty + :qty, "
                                            + "reservedQty = reservedQty - :qty, "
                                            + "version = version + :one, "
                                            + "updatedAt = :now")
                            .conditionExpression("attribute_exists(sku) AND reservedQty >= :qty")
                            .expressionAttributeValues(Map.of(
                                    ":qty", n(line.quantity()),
                                    ":one", n(1),
                                    ":now", s(now.toString())
                            ))
                            .build())
                    .build());
        }

        try {
            dynamoDb.transactWriteItems(TransactWriteItemsRequest.builder()
                    .transactItems(txItems)
                    .build());
            return ReleaseOutcome.RELEASED;
        } catch (TransactionCanceledException ex) {
            return ReleaseOutcome.ALREADY_RELEASED_OR_NOT_FOUND;
        }
    }

    public InventoryItem restock(String sku, int quantityToAdd) {
        var resp = dynamoDb.updateItem(UpdateItemRequest.builder()
                .tableName(inventoryTable)
                .key(Map.of("sku", s(sku)))
                .updateExpression("SET availableQty = availableQty + :qty, version = version + :one, updatedAt = :now")
                .conditionExpression("attribute_exists(sku)")
                .expressionAttributeValues(Map.of(
                        ":qty", n(quantityToAdd),
                        ":one", n(1),
                        ":now", s(Instant.now().toString())
                ))
                .returnValues(software.amazon.awssdk.services.dynamodb.model.ReturnValue.ALL_NEW)
                .build());
        return toInventoryItem(resp.attributes());
    }

    public boolean markEventProcessedIfAbsent(
            String consumerName,
            String eventId,
            String eventType,
            String correlationId
    ) {
        long expiresAt = Instant.now().plus(processedEventTtlDays, ChronoUnit.DAYS).getEpochSecond();
        try {
            dynamoDb.putItem(PutItemRequest.builder()
                    .tableName(processedEventsTable)
                    .item(Map.of(
                            "consumerEventKey", s(consumerName + "#" + eventId),
                            "consumerName", s(consumerName),
                            "eventId", s(eventId),
                            "eventType", s(eventType),
                            "correlationId", s(correlationId != null ? correlationId : ""),
                            "processedAt", s(Instant.now().toString()),
                            "expiresAt", n(expiresAt)
                    ))
                    .conditionExpression("attribute_not_exists(consumerEventKey)")
                    .build());
            return true;
        } catch (ConditionalCheckFailedException ex) {
            return false;
        }
    }

    private InventoryItem toInventoryItem(Map<String, AttributeValue> item) {
        return new InventoryItem(
                item.get("sku").s(),
                item.get("productName").s(),
                item.getOrDefault("category", s("General")).s(),
                item.getOrDefault("description", s("")).s(),
                Long.parseLong(item.get("priceCents").n()),
                item.getOrDefault("currency", s("USD")).s(),
                Integer.parseInt(item.get("availableQty").n()),
                Integer.parseInt(item.getOrDefault("reservedQty", n(0)).n()),
                Long.parseLong(item.getOrDefault("version", n(1)).n()),
                item.containsKey("updatedAt") ? Instant.parse(item.get("updatedAt").s()) : Instant.now()
        );
    }

    private String serializeItems(List<ReservationLineItem> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize reservation items", e);
        }
    }

    private List<ReservationLineItem> deserializeItems(String json) {
        try {
            return objectMapper.readValue(json, LINE_ITEMS_TYPE);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialize reservation items", e);
        }
    }

    private static AttributeValue s(String v) {
        return AttributeValue.builder().s(v).build();
    }

    private static AttributeValue n(long v) {
        return AttributeValue.builder().n(Long.toString(v)).build();
    }
}
