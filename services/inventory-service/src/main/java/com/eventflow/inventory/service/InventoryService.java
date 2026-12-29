package com.eventflow.inventory.service;

import com.eventflow.inventory.domain.DomainEvent;
import com.eventflow.inventory.domain.ReservationLineItem;
import com.eventflow.inventory.messaging.SnsEventPublisher;
import com.eventflow.inventory.repository.DynamoDbInventoryRepository;
import com.eventflow.inventory.repository.DynamoDbInventoryRepository.ReleaseOutcome;
import com.eventflow.inventory.repository.DynamoDbInventoryRepository.ReserveOutcome;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final DynamoDbInventoryRepository repository;
    private final SnsEventPublisher eventPublisher;
    private final AtomicBoolean forceTransientFailure = new AtomicBoolean(false);

    public InventoryService(DynamoDbInventoryRepository repository, SnsEventPublisher eventPublisher) {
        this.repository = repository;
        this.eventPublisher = eventPublisher;
    }

    public void setForceTransientFailure(boolean enabled) {
        this.forceTransientFailure.set(enabled);
        log.warn("Inventory failure simulation set to forceTransientFailure={}", enabled);
    }

    public boolean isForceTransientFailure() {
        return forceTransientFailure.get();
    }

    @SuppressWarnings("unchecked")
    public void handleOrderCreated(DomainEvent event) {
        if (forceTransientFailure.get()) {
            throw new IllegalStateException("Simulated transient inventory worker failure for DLQ testing");
        }

        String orderId = event.aggregateId();
        Map<String, Object> payload = event.payload();
        List<Map<String, Object>> rawItems = (List<Map<String, Object>>) payload.get("items");
        List<ReservationLineItem> items = rawItems.stream()
                .map(m -> new ReservationLineItem(
                        String.valueOf(m.get("sku")),
                        ((Number) m.get("quantity")).intValue()))
                .toList();

        ReserveOutcome outcome = repository.reserveAtomically(orderId, items, event.correlationId());
        switch (outcome) {
            case RESERVED -> {
                log.info("Inventory reserved orderId={} items={} correlationId={}",
                        orderId, items.size(), event.correlationId());
                DomainEvent reserved = new DomainEvent(
                        UUID.randomUUID().toString(),
                        "InventoryReserved",
                        orderId,
                        event.correlationId(),
                        Instant.now(),
                        DomainEvent.CURRENT_SCHEMA_VERSION,
                        Map.of(
                                "orderId", orderId,
                                "customerId", String.valueOf(payload.getOrDefault("customerId", "guest")),
                                "totalAmountCents", payload.get("totalAmountCents"),
                                "currency", String.valueOf(payload.getOrDefault("currency", "USD")),
                                "items", rawItems
                        )
                );
                eventPublisher.publish(reserved);
            }
            case ALREADY_RESERVED -> log.info("Duplicate reservation ignored orderId={}", orderId);
            case INSUFFICIENT_STOCK -> {
                log.warn("Insufficient stock for orderId={} items={}", orderId, items);
                DomainEvent failed = new DomainEvent(
                        UUID.randomUUID().toString(),
                        "InventoryReservationFailed",
                        orderId,
                        event.correlationId(),
                        Instant.now(),
                        DomainEvent.CURRENT_SCHEMA_VERSION,
                        Map.of(
                                "orderId", orderId,
                                "customerId", String.valueOf(payload.getOrDefault("customerId", "guest")),
                                "reason", "Insufficient inventory stock for one or more items"
                        )
                );
                eventPublisher.publish(failed);
            }
        }
    }

    public void handlePaymentFailed(DomainEvent event) {
        String orderId = event.aggregateId();
        ReleaseOutcome outcome = repository.releaseReservationAtomically(orderId);
        if (outcome == ReleaseOutcome.RELEASED) {
            log.info("Compensating release succeeded orderId={} correlationId={}",
                    orderId, event.correlationId());
        } else {
            log.info("Compensating release skipped (already released or none) orderId={}", orderId);
        }
    }
}
