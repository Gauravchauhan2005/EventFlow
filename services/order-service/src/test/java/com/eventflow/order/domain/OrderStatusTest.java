package com.eventflow.order.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrderStatusTest {

    @Test
    void allowsForwardTransitions() {
        assertThat(OrderStatus.PENDING.canTransitionTo(OrderStatus.RESERVED)).isTrue();
        assertThat(OrderStatus.PENDING.canTransitionTo(OrderStatus.FAILED)).isTrue();
        assertThat(OrderStatus.RESERVED.canTransitionTo(OrderStatus.PAID)).isTrue();
        assertThat(OrderStatus.RESERVED.canTransitionTo(OrderStatus.FAILED)).isTrue();
    }

    @Test
    void rejectsBackwardAndInvalidTransitions() {
        assertThat(OrderStatus.PENDING.canTransitionTo(OrderStatus.PAID)).isFalse();
        assertThat(OrderStatus.RESERVED.canTransitionTo(OrderStatus.PENDING)).isFalse();
        assertThat(OrderStatus.PAID.canTransitionTo(OrderStatus.FAILED)).isFalse();
        assertThat(OrderStatus.PAID.canTransitionTo(OrderStatus.RESERVED)).isFalse();
        assertThat(OrderStatus.PAID.canTransitionTo(OrderStatus.PENDING)).isFalse();
        assertThat(OrderStatus.FAILED.canTransitionTo(OrderStatus.RESERVED)).isFalse();
        assertThat(OrderStatus.FAILED.canTransitionTo(OrderStatus.PAID)).isFalse();
    }

    @Test
    void marksTerminalStatesAccurately() {
        assertThat(OrderStatus.PENDING.isTerminal()).isFalse();
        assertThat(OrderStatus.RESERVED.isTerminal()).isFalse();
        assertThat(OrderStatus.PAID.isTerminal()).isTrue();
        assertThat(OrderStatus.FAILED.isTerminal()).isTrue();
    }
}
