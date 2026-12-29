package com.eventflow.order.messaging;

import com.eventflow.order.domain.DomainEvent;
import com.eventflow.order.filter.CorrelationIdFilter;
import com.eventflow.order.repository.ProcessedEventRepository;
import com.eventflow.order.service.OrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.awspring.cloud.sqs.annotation.SqsListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Consumes downstream Saga events (InventoryReserved, InventoryReservationFailed,
 * PaymentSucceeded, PaymentFailed) from order-status-events-queue and projects them
 * onto OrdersTable using an idempotent Inbox check + monotonic state transitions.
 */
@Component
@ConditionalOnProperty(name = "eventflow.messaging.sqs-listener-enabled", havingValue = "true", matchIfMissing = true)
public class OrderStatusEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(OrderStatusEventConsumer.class);
    private static final String CONSUMER_NAME = "order-status-projector";

    private final ObjectMapper objectMapper;
    private final ProcessedEventRepository processedEventRepository;
    private final OrderService orderService;

    public OrderStatusEventConsumer(
            ObjectMapper objectMapper,
            ProcessedEventRepository processedEventRepository,
            OrderService orderService
    ) {
        this.objectMapper = objectMapper;
        this.processedEventRepository = processedEventRepository;
        this.orderService = orderService;
    }

    @SqsListener("${eventflow.messaging.order-status-queue-name}")
    public void onMessage(String rawBody) throws Exception {
        DomainEvent event = objectMapper.readValue(rawBody, DomainEvent.class);
        MDC.put(CorrelationIdFilter.MDC_CORRELATION_ID, event.correlationId());
        MDC.put("eventId", event.eventId());
        MDC.put("orderId", event.aggregateId());
        try {
            boolean firstTime = processedEventRepository.markProcessedIfAbsent(
                    CONSUMER_NAME,
                    event.eventId(),
                    event.eventType(),
                    event.correlationId()
            );
            if (!firstTime) {
                log.info("Duplicate event skipped by inbox consumer={} eventId={} eventType={}",
                        CONSUMER_NAME, event.eventId(), event.eventType());
                return;
            }
            orderService.applyLifecycleEvent(event);
        } finally {
            MDC.clear();
        }
    }
}
