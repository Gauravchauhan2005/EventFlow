package com.eventflow.order.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "eventflow")
public record OrderProperties(
        Aws aws,
        DynamoDb dynamodb,
        Messaging messaging,
        Idempotency idempotency,
        Cors cors
) {
    public record Aws(
            String region,
            String endpoint,
            String accessKeyId,
            String secretAccessKey
    ) {}

    public record DynamoDb(
            String ordersTable,
            String inventoryTable,
            String idempotencyTable,
            String processedEventsTable
    ) {}

    public record Messaging(
            String orderEventsTopicArn,
            String orderStatusQueueName,
            int processedEventTtlDays,
            boolean sqsListenerEnabled
    ) {}

    public record Idempotency(
            int ttlHours,
            int leaseSeconds
    ) {}

    public record Cors(
            String allowedOrigins
    ) {}
}
