package com.eventflow.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "eventflow")
public record PaymentProperties(
        Aws aws,
        Messaging messaging,
        Simulation simulation,
        Cors cors
) {
    public record Aws(String region, String endpoint, String accessKeyId, String secretAccessKey) {}

    public record Messaging(
            String orderEventsTopicArn,
            String paymentQueueName,
            boolean sqsListenerEnabled,
            boolean outboxRelayEnabled
    ) {}

    public record Simulation(
            double failureRate,
            double timeoutRate,
            int maxRetries,
            long initialBackoffMs
    ) {}

    public record Cors(String allowedOrigins) {}
}
