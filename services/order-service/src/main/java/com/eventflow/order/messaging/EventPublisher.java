package com.eventflow.order.messaging;

import com.eventflow.order.domain.DomainEvent;

public interface EventPublisher {
    void publish(DomainEvent event);
}
