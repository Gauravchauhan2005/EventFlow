package com.eventflow.inventory.messaging;

import com.eventflow.inventory.domain.DomainEvent;
import com.eventflow.inventory.repository.DynamoDbInventoryRepository;
import com.eventflow.inventory.service.InventoryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.awspring.cloud.sqs.annotation.SqsListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Consumes OrderCreated (reserve stock) and PaymentFailed (compensating release)
 * from inventory-order-events-queue.
 *
 * Reliability design:
 *  - Reservation/release handlers are natively idempotent via conditional DynamoDB
 *    TransactWriteItems on InventoryReservationsTable.
 *  - We record the event in ProcessedEventsTable (Inbox) AFTER successful handling so
 *    transient failures trigger SQS retry -> DLQ (maxReceiveCount=3) instead of being
 *    silently swallowed on retry!
 */
@Component
@ConditionalOnProperty(name = "eventflow.messaging.sqs-listener-enabled", havingValue = "true", matchIfMissing = true)
public class InventoryEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(InventoryEventConsumer.class);
    private static final String CONSUMER_NAME = "inventory-worker";

    private final ObjectMapper objectMapper;
    private final DynamoDbInventoryRepository repository;
    private final InventoryService inventoryService;

    public InventoryEventConsumer(
            ObjectMapper objectMapper,
            DynamoDbInventoryRepository repository,
            InventoryService inventoryService
    ) {
        this.objectMapper = objectMapper;
        this.repository = repository;
        this.inventoryService = inventoryService;
    }

    @SqsListener("${eventflow.messaging.inventory-queue-name}")
    public void onMessage(String rawBody) throws Exception {
        DomainEvent event = objectMapper.readValue(rawBody, DomainEvent.class);
        MDC.put("correlationId", event.correlationId());
        MDC.put("eventId", event.eventId());
        MDC.put("orderId", event.aggregateId());
        try {
            switch (event.eventType()) {
                case "OrderCreated" -> inventoryService.handleOrderCreated(event);
                case "PaymentFailed" -> inventoryService.handlePaymentFailed(event);
                default -> log.debug("Ignoring unrelated eventType={}", event.eventType());
            }
            repository.markEventProcessedIfAbsent(
                    CONSUMER_NAME, event.eventId(), event.eventType(), event.correlationId());
        } finally {
            MDC.clear();
        }
    }
}
