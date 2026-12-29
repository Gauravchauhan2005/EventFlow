package com.eventflow.order.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Monotonic order state machine.
 * Terminal states (PAID, FAILED) can NEVER transition to another state, protecting
 * against delayed or duplicated SNS/SQS messages under at-least-once delivery.
 */
public enum OrderStatus {
    PENDING,
    RESERVED,
    PAID,
    FAILED;

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS = new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(PENDING, EnumSet.of(RESERVED, FAILED));
        ALLOWED_TRANSITIONS.put(RESERVED, EnumSet.of(PAID, FAILED));
        ALLOWED_TRANSITIONS.put(PAID, EnumSet.noneOf(OrderStatus.class));
        ALLOWED_TRANSITIONS.put(FAILED, EnumSet.noneOf(OrderStatus.class));
    }

    public boolean canTransitionTo(OrderStatus target) {
        return ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }

    public boolean isTerminal() {
        return this == PAID || this == FAILED;
    }
}
