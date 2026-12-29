package com.eventflow.order.service;

import com.eventflow.order.dto.CreateOrderRequest;
import com.eventflow.order.dto.OrderItemRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Produces a deterministic SHA-256 fingerprint of an order request.
 * Allows Order Service to reject accidental reuse of the same Idempotency-Key
 * with a different payload (HTTP 422) rather than silently returning the wrong order.
 */
@Component
public class RequestHasher {

    public String hash(CreateOrderRequest request) {
        String canonicalItems = request.items().stream()
                .sorted(Comparator.comparing(OrderItemRequest::sku))
                .map(i -> i.sku().trim() + ":" + i.quantity())
                .collect(Collectors.joining("|"));
        String canonical = request.customerId().trim() + "::" + canonicalItems;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
