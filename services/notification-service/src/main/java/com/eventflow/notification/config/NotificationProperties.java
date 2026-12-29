package com.eventflow.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "eventflow")
public record NotificationProperties(
        Aws aws,
        DynamoDb dynamodb,
        Messaging messaging,
        Cors cors
) {
    public record Aws(String region, String endpoint, String accessKeyId, String secretAccessKey) {}
    public record DynamoDb(String processedEventsTable) {}
    public record Messaging(String notificationQueueName, int processedEventTtlDays, boolean sqsListenerEnabled) {}
    public record Cors(String allowedOrigins) {}
}
