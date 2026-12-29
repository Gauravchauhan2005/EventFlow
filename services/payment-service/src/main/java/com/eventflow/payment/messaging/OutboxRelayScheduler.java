package com.eventflow.payment.messaging;

import com.eventflow.payment.config.PaymentProperties;
import com.eventflow.payment.entity.OutboxEventEntity;
import com.eventflow.payment.repository.OutboxEventRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.MessageAttributeValue;
import software.amazon.awssdk.services.sns.model.PublishRequest;

/**
 * Transactional Outbox Relay.
 * Polls pending rows in outbox_events (using SKIP LOCKED + partial index),
 * publishes them to SNS, and marks them PUBLISHED. On transient SNS errors,
 * applies exponential backoff on next_attempt_at.
 */
@Component
public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxEventRepository outboxRepository;
    private final SnsClient snsClient;
    private final String topicArn;
    private final boolean enabled;

    public OutboxRelayScheduler(OutboxEventRepository outboxRepository, SnsClient snsClient, PaymentProperties props) {
        this.outboxRepository = outboxRepository;
        this.snsClient = snsClient;
        this.topicArn = props.messaging().orderEventsTopicArn();
        this.enabled = props.messaging().outboxRelayEnabled();
    }

    @Scheduled(fixedDelay = 1000)
    @Transactional
    public void scheduledRelay() {
        if (enabled) {
            relayPendingEvents();
        }
    }

    @Transactional
    public int relayPendingEvents() {
        List<OutboxEventEntity> batch = outboxRepository.claimPendingBatch(Instant.now(), 25);
        int publishedCount = 0;

        for (OutboxEventEntity row : batch) {
            try {
                snsClient.publish(PublishRequest.builder()
                        .topicArn(topicArn)
                        .message(row.getPayload())
                        .messageAttributes(Map.of(
                                "eventType", attr(row.getEventType()),
                                "eventId", attr(row.getEventId()),
                                "correlationId", attr(row.getCorrelationId())
                        ))
                        .build());
                row.markPublished(Instant.now());
                publishedCount++;
                log.info("Outbox relayed eventType={} eventId={} orderId={} correlationId={}",
                        row.getEventType(), row.getEventId(), row.getAggregateId(), row.getCorrelationId());
            } catch (Exception ex) {
                long delaySeconds = Math.min(300L, 1L << Math.min(row.getRetryCount(), 8));
                row.markRetry(ex.getMessage(), Instant.now().plusSeconds(delaySeconds));
                log.error("Outbox publish failed eventId={} retryCount={} nextDelaySec={}",
                        row.getEventId(), row.getRetryCount(), delaySeconds, ex);
            }
        }
        return publishedCount;
    }

    private static MessageAttributeValue attr(String val) {
        return MessageAttributeValue.builder().dataType("String").stringValue(val != null ? val : "").build();
    }
}
