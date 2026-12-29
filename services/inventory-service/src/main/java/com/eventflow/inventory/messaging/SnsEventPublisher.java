package com.eventflow.inventory.messaging;

import com.eventflow.inventory.config.InventoryProperties;
import com.eventflow.inventory.domain.DomainEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.MessageAttributeValue;
import software.amazon.awssdk.services.sns.model.PublishRequest;

@Component
public class SnsEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(SnsEventPublisher.class);

    private final SnsClient snsClient;
    private final String topicArn;
    private final ObjectMapper objectMapper;

    public SnsEventPublisher(SnsClient snsClient, InventoryProperties props, ObjectMapper objectMapper) {
        this.snsClient = snsClient;
        this.topicArn = props.messaging().orderEventsTopicArn();
        this.objectMapper = objectMapper;
    }

    public void publish(DomainEvent event) {
        try {
            String messageJson = objectMapper.writeValueAsString(event);
            var resp = snsClient.publish(PublishRequest.builder()
                    .topicArn(topicArn)
                    .message(messageJson)
                    .messageAttributes(Map.of(
                            "eventType", attr(event.eventType()),
                            "eventId", attr(event.eventId()),
                            "correlationId", attr(event.correlationId())
                    ))
                    .build());
            log.info("Published event eventType={} eventId={} orderId={} correlationId={} snsMessageId={}",
                    event.eventType(), event.eventId(), event.aggregateId(),
                    event.correlationId(), resp.messageId());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to publish " + event.eventType()
                    + " for order " + event.aggregateId(), e);
        }
    }

    private static MessageAttributeValue attr(String val) {
        return MessageAttributeValue.builder().dataType("String").stringValue(val != null ? val : "").build();
    }
}
