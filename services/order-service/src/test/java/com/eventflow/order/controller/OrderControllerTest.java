package com.eventflow.order.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eventflow.order.domain.OrderStatus;
import com.eventflow.order.dto.OrderItemResponse;
import com.eventflow.order.dto.OrderResponse;
import com.eventflow.order.service.OrderService;
import com.eventflow.order.service.OrderService.CreateOrderResult;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrderController.class)
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OrderService orderService;

    @Test
    void returns400WhenIdempotencyKeyHeaderIsMissing() throws Exception {
        String body = """
                {"customerId":"cust-1","items":[{"sku":"SKU-KB-002","quantity":1}]}
                """;
        mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MISSING_IDEMPOTENCY_KEY"));
    }

    @Test
    void returns400WhenValidationFails() throws Exception {
        String body = """
                {"customerId":"","items":[{"sku":"","quantity":0}]}
                """;
        mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors.customerId").exists());
    }

    @Test
    void returns201WithCorrelationAndLocationHeadersOnCreate() throws Exception {
        OrderResponse response = new OrderResponse(
                "ORD-ABCD1234",
                "cust-1",
                OrderStatus.PENDING,
                List.of(new OrderItemResponse("SKU-KB-002", "Keyboard", 2, 14900, 29800)),
                29800,
                "USD",
                "idem-201",
                "my-corr-id",
                null,
                null,
                Instant.now(),
                Instant.now(),
                1L
        );
        when(orderService.createOrder(any(), eq("idem-201"), eq("my-corr-id")))
                .thenReturn(new CreateOrderResult(response, false, 201));

        String body = """
                {"customerId":"cust-1","items":[{"sku":"SKU-KB-002","quantity":2}]}
                """;
        mockMvc.perform(post("/api/v1/orders")
                        .header("Idempotency-Key", "idem-201")
                        .header("X-Correlation-Id", "my-corr-id")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/orders/ORD-ABCD1234"))
                .andExpect(header().string("X-Correlation-Id", "my-corr-id"))
                .andExpect(jsonPath("$.orderId").value("ORD-ABCD1234"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }
}
