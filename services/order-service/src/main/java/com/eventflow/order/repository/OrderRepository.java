package com.eventflow.order.repository;

import com.eventflow.order.domain.Order;
import com.eventflow.order.domain.OrderStatus;
import java.util.List;
import java.util.Optional;

public interface OrderRepository {

    void saveNewOrder(Order order);

    Optional<Order> findById(String orderId);

    List<Order> findRecentOrders(int limit);

    List<Order> findByStatus(OrderStatus status, int limit);

    long countByStatus(OrderStatus status);

    /**
     * Atomically updates status ONLY if the current status is allowed to transition to target.
     * Prevents delayed or duplicated events from reverting terminal states (PAID / FAILED).
     *
     * @return true if the transition was applied, false if skipped due to stale/duplicate/terminal state.
     */
    boolean transitionStatus(
            String orderId,
            OrderStatus expectedCurrentStatus,
            OrderStatus newStatus,
            String paymentReference,
            String failureReason
    );
}
