package com.eventflow.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.eventflow.order.config.OrderProperties;
import com.eventflow.order.domain.CatalogItem;
import com.eventflow.order.domain.DomainEvent;
import com.eventflow.order.domain.IdempotencyRecord;
import com.eventflow.order.domain.IdempotencyStatus;
import com.eventflow.order.domain.Order;
import com.eventflow.order.domain.OrderItem;
import com.eventflow.order.domain.OrderStatus;
import com.eventflow.order.dto.CreateOrderRequest;
import com.eventflow.order.dto.OrderItemRequest;
import com.eventflow.order.dto.OrderResponse;
import com.eventflow.order.exception.ApiException;
import com.eventflow.order.exception.IdempotencyKeyConflictException;
import com.eventflow.order.messaging.EventPublisher;
import com.eventflow.order.repository.IdempotencyRepository;
import com.eventflow.order.repository.InventoryCatalogReader;
import com.eventflow.order.repository.OrderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private IdempotencyRepository idempotencyRepository;
    @Mock
    private InventoryCatalogReader catalogReader;
    @Mock
    private EventPublisher eventPublisher;

    private ObjectMapper objectMapper;
    private RequestHasher requestHasher;
    private OrderService orderService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        requestHasher = new RequestHasher();
        OrderProperties props = new OrderProperties(
                new OrderProperties.Aws("us-east-1", "http://localhost:4566", "test", "test"),
                new OrderProperties.DynamoDb("OrdersTable", "InventoryTable", "IdempotencyTable", "ProcessedEventsTable"),
                new OrderProperties.Messaging("arn:aws:sns:us-east-1:000000000000:eventflow-order-events", "q", 7, false),
                new OrderProperties.Idempotency(24, 30),
                new OrderProperties.Cors("http://localhost:5173")
        );
        orderService = new OrderService(
                orderRepository,
                idempotencyRepository,
                catalogReader,
                eventPublisher,
                requestHasher,
                objectMapper,
                props,
                new SimpleMeterRegistry()
        );
    }

    @Test
    void createOrderPersistsPendingOrderPublishesEventAndCompletesIdempotency() {
        CreateOrderRequest req = new CreateOrderRequest(
                "cust-1",
                List.of(new OrderItemRequest("SKU-KB-002", 2))
        );
        when(idempotencyRepository.tryAcquire(any(), anyLong())).thenReturn(true);
        when(catalogReader.findBySku("SKU-KB-002")).thenReturn(Optional.of(
                new CatalogItem("SKU-KB-002", "TactileMech 75 Keyboard", "Peripherals", "desc", 14900L, "USD", 40, 0)
        ));

        var result = orderService.createOrder(req, "idem-key-1", "corr-123");

        assertThat(result.replayed()).isFalse();
        assertThat(result.statusCode()).isEqualTo(201);
        assertThat(result.response().status()).isEqualTo(OrderStatus.PENDING);
        assertThat(result.response().totalAmountCents()).isEqualTo(29800L);
        assertThat(result.response().correlationId()).isEqualTo("corr-123");

        verify(orderRepository).saveNewOrder(any(Order.class));
        ArgumentCaptor<DomainEvent> eventCaptor = ArgumentCaptor.forClass(DomainEvent.class);
        verify(eventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().eventType()).isEqualTo("OrderCreated");
        assertThat(eventCaptor.getValue().correlationId()).isEqualTo("corr-123");
        verify(idempotencyRepository).markCompleted(eq("idem-key-1"), eq(201), anyString());
    }

    @Test
    void createOrderReplaysCachedResponseForCompletedIdempotencyKey() throws Exception {
        CreateOrderRequest req = new CreateOrderRequest(
                "cust-1",
                List.of(new OrderItemRequest("SKU-KB-002", 1))
        );
        OrderResponse cached = new OrderResponse(
                "ORD-12345678", "cust-1", OrderStatus.PENDING, List.of(), 14900L, "USD",
                "idem-dup", "corr-1", null, null, Instant.now(), Instant.now(), 1L
        );
        String cachedJson = objectMapper.writeValueAsString(cached);

        when(idempotencyRepository.tryAcquire(any(), anyLong())).thenReturn(false);
        when(idempotencyRepository.findByKey("idem-dup")).thenReturn(Optional.of(new IdempotencyRecord(
                "idem-dup",
                requestHasher.hash(req),
                IdempotencyStatus.COMPLETED,
                "ORD-12345678",
                201,
                cachedJson,
                Instant.now().plusSeconds(30).getEpochSecond(),
                Instant.now().plusSeconds(3600).getEpochSecond(),
                Instant.now().toString()
        )));

        var result = orderService.createOrder(req, "idem-dup", "corr-2");

        assertThat(result.replayed()).isTrue();
        assertThat(result.response().orderId()).isEqualTo("ORD-12345678");
        verify(orderRepository, never()).saveNewOrder(any());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    void createOrderRejectsPayloadMismatchOnSameIdempotencyKey() {
        CreateOrderRequest original = new CreateOrderRequest(
                "cust-1",
                List.of(new OrderItemRequest("SKU-KB-002", 1))
        );
        CreateOrderRequest different = new CreateOrderRequest(
                "cust-1",
                List.of(new OrderItemRequest("SKU-KB-002", 5))
        );

        when(idempotencyRepository.tryAcquire(any(), anyLong())).thenReturn(false);
        when(idempotencyRepository.findByKey("idem-clash")).thenReturn(Optional.of(new IdempotencyRecord(
                "idem-clash",
                requestHasher.hash(original),
                IdempotencyStatus.COMPLETED,
                "ORD-1",
                201,
                "{}",
                Instant.now().plusSeconds(30).getEpochSecond(),
                Instant.now().plusSeconds(3600).getEpochSecond(),
                Instant.now().toString()
        )));

        assertThatThrownBy(() -> orderService.createOrder(different, "idem-clash", "corr-3"))
                .isInstanceOf(IdempotencyKeyConflictException.class)
                .hasMessageContaining("different request payload");
    }

    @Test
    void createOrderRejectsConcurrentInProgressIdempotencyKey() {
        CreateOrderRequest req = new CreateOrderRequest(
                "cust-1",
                List.of(new OrderItemRequest("SKU-KB-002", 1))
        );
        when(idempotencyRepository.tryAcquire(any(), anyLong())).thenReturn(false);
        when(idempotencyRepository.findByKey("idem-busy")).thenReturn(Optional.of(new IdempotencyRecord(
                "idem-busy",
                requestHasher.hash(req),
                IdempotencyStatus.IN_PROGRESS,
                "ORD-1",
                null,
                null,
                Instant.now().plusSeconds(30).getEpochSecond(),
                Instant.now().plusSeconds(3600).getEpochSecond(),
                Instant.now().toString()
        )));

        assertThatThrownBy(() -> orderService.createOrder(req, "idem-busy", "corr-4"))
                .isInstanceOf(IdempotencyKeyConflictException.class)
                .hasMessageContaining("currently being processed");
    }

    @Test
    void createOrderMarksIdempotencyFailedOnUnknownSku() {
        CreateOrderRequest req = new CreateOrderRequest(
                "cust-1",
                List.of(new OrderItemRequest("SKU-UNKNOWN", 1))
        );
        when(idempotencyRepository.tryAcquire(any(), anyLong())).thenReturn(true);
        when(catalogReader.findBySku("SKU-UNKNOWN")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.createOrder(req, "idem-bad-sku", "corr-5"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Unknown product SKU");
        verify(idempotencyRepository).markFailed(eq("idem-bad-sku"), eq(400), anyString());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    void applyLifecycleEventIgnoresDelayedEventAgainstTerminalState() {
        Order paidOrder = new Order(
                "ORD-PAID", "cust-1", Order.ENTITY_TYPE_ORDER, OrderStatus.PAID,
                List.of(new OrderItem("SKU-KB-002", "Keyboard", 1, 14900, 14900)),
                14900, "USD", "k1", "c1", null, "TXN-1",
                Instant.now(), Instant.now(), 3L
        );
        when(orderRepository.findById("ORD-PAID")).thenReturn(Optional.of(paidOrder));

        DomainEvent staleFailedEvent = new DomainEvent(
                "evt-stale", "PaymentFailed", "ORD-PAID", "c1", Instant.now(), 1,
                Map.of("reason", "delayed duplicate")
        );
        orderService.applyLifecycleEvent(staleFailedEvent);

        verify(orderRepository, never()).transitionStatus(any(), any(), any(), any(), any());
    }

    @Test
    void applyLifecycleEventPreventsPaymentBeforeInventoryReservation() {
        Order pendingOrder = new Order(
                "ORD-PEND", "cust-1", Order.ENTITY_TYPE_ORDER, OrderStatus.PENDING,
                List.of(new OrderItem("SKU-KB-002", "Keyboard", 1, 14900, 14900)),
                14900, "USD", "k2", "c2", null, null,
                Instant.now(), Instant.now(), 1L
        );
        when(orderRepository.findById("ORD-PEND")).thenReturn(Optional.of(pendingOrder));

        DomainEvent outOfOrderPaid = new DomainEvent(
                "evt-early-paid", "PaymentSucceeded", "ORD-PEND", "c2", Instant.now(), 1,
                Map.of("transactionRef", "TXN-EARLY")
        );
        orderService.applyLifecycleEvent(outOfOrderPaid);

        verify(orderRepository, never()).transitionStatus(any(), any(), any(), any(), any());
    }
}
