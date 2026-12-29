package com.eventflow.order.repository;

import com.eventflow.order.config.OrderProperties;
import com.eventflow.order.domain.CatalogItem;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;

/**
 * Read-only lookup into InventoryTable so Order Service uses authoritative server-side
 * pricing (never trusting client-submitted prices). Stock reservation itself is performed
 * exclusively and atomically by Inventory Service upon receiving OrderCreated.
 */
@Repository
public class DynamoDbInventoryCatalogReader implements InventoryCatalogReader {

    private final DynamoDbClient dynamoDb;
    private final String tableName;

    public DynamoDbInventoryCatalogReader(DynamoDbClient dynamoDb, OrderProperties props) {
        this.dynamoDb = dynamoDb;
        this.tableName = props.dynamodb().inventoryTable();
    }

    @Override
    public Optional<CatalogItem> findBySku(String sku) {
        var resp = dynamoDb.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("sku", AttributeValue.builder().s(sku).build()))
                .build());
        if (!resp.hasItem() || resp.item().isEmpty()) {
            return Optional.empty();
        }
        Map<String, AttributeValue> item = resp.item();
        return Optional.of(new CatalogItem(
                item.get("sku").s(),
                item.get("productName").s(),
                item.getOrDefault("category", AttributeValue.builder().s("General").build()).s(),
                item.getOrDefault("description", AttributeValue.builder().s("").build()).s(),
                Long.parseLong(item.get("priceCents").n()),
                item.getOrDefault("currency", AttributeValue.builder().s("USD").build()).s(),
                Integer.parseInt(item.get("availableQty").n()),
                Integer.parseInt(item.getOrDefault("reservedQty", AttributeValue.builder().n("0").build()).n())
        ));
    }
}
