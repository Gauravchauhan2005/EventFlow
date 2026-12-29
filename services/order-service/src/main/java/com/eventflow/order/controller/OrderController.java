package com.eventflow.order.controller;

import com.eventflow.order.domain.OrderStatus;
import com.eventflow.order.dto.CreateOrderRequest;
import com.eventflow.order.dto.OrderListResponse;
import com.eventflow.order.dto.OrderResponse;
import com.eventflow.order.dto.OrderStatsResponse;
import com.eventflow.order.filter.CorrelationIdFilter;
import com.eventflow.order.service.OrderService;
import com.eventflow.order.service.OrderService.CreateOrderResult;
import jakarta.validation.Valid;
import java.net.URI;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_CORRELATION_ID);
        CreateOrderResult result = orderService.createOrder(request, idempotencyKey, correlationId);

        ResponseEntity.BodyBuilder builder = result.replayed()
                ? ResponseEntity.status(result.statusCode()).header("X-Idempotency-Replayed", "true")
                : ResponseEntity.status(HttpStatus.CREATED)
                        .location(URI.create("/api/v1/orders/" + result.response().orderId()));

        return builder.body(result.response());
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<OrderResponse> getOrder(@PathVariable String orderId) {
        return ResponseEntity.ok(orderService.getOrder(orderId));
    }

    @GetMapping
    public ResponseEntity<OrderListResponse> listOrders(
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return ResponseEntity.ok(orderService.listOrders(status, limit));
    }

    @GetMapping("/stats")
    public ResponseEntity<OrderStatsResponse> getStats() {
        return ResponseEntity.ok(orderService.getStats());
    }
}
