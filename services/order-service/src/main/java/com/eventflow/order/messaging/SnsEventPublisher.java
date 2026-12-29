package com.eventflow.order.messaging;

import com.eventflow.order.config.OrderProperties;
import com.eventflow.order.domain.DomainEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.MessageAttributeValue;
import software.amazon.awssdk.services.sns.model.PublishRequest;

/**
 * Publishes domain events to SNS Standard topic with message attributes used by
 * SNS FilterPolicy routing (eventType) and end-to-end tracing (correlationId, eventId).
 */
@Component
public class SnsEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(SnsEventPublisher.class);

    private final SnsClient snsClient;
    private final String topicArn;
    private final ObjectMapper objectMapper;

    public SnsEventPublisher(SnsClient snsClient, OrderProperties props, ObjectMapper objectMapper) {
        this.snsClient = snsClient;
        this.topicArn = props.messaging().orderEventsTopicArn();
        this.objectMapper = objectMapper;
    }

    @Override
    public void publish(DomainEvent event) {
        try {
            String messageJson = objectMapper.writeValueAsString(event);
            var response = snsClient.publish(PublishRequest.builder()
                    .topicArn(topicArn)
                    .message(messageJson)
                    .messageAttributes(Map.of(
                            "eventType", stringAttr(event.eventType()),
                            "eventId", stringAttr(event.eventId()),
                            "correlationId", stringAttr(event.correlationId())
                    ))
                    .build());
            log.info("Published event eventType={} eventId={} aggregateId={} correlationId={} snsMessageId={}",
                    event.eventType(), event.eventId(), event.aggregateId(),
                    event.correlationId(), response.messageId());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to publish SNS event " + event.eventType()
                    + " for aggregate " + event.aggregateId(), e);
        }
    }

    private static MessageAttributeValue stringAttr(String value) {
        return MessageAttributeValue.builder()
                .dataType("String")
                .stringValue(value != null ? value : "")
                .build();
    }
}
