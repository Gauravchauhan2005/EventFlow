package com.eventflow.inventory.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "eventflow")
public record InventoryProperties(
        Aws aws,
        DynamoDb dynamodb,
        Messaging messaging,
        Cors cors
) {
    public record Aws(String region, String endpoint, String accessKeyId, String secretAccessKey) {}

    public record DynamoDb(
            String inventoryTable,
            String reservationsTable,
            String processedEventsTable
    ) {}

    public record Messaging(
            String orderEventsTopicArn,
            String inventoryQueueName,
            String inventoryDlqName,
            String paymentQueueName,
            String paymentDlqName,
            String orderStatusQueueName,
            String orderStatusDlqName,
            String notificationQueueName,
            String notificationDlqName,
            int processedEventTtlDays,
            boolean sqsListenerEnabled
    ) {}

    public record Cors(String allowedOrigins) {}
}
