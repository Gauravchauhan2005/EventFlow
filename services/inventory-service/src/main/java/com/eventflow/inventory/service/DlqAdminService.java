package com.eventflow.inventory.service;

import com.eventflow.inventory.config.InventoryProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * Inspects and safely replays messages from EventFlow Dead Letter Queues back to
 * their primary queues. Guarantees delete-after-send so messages are never lost if
 * replay crashes mid-flight (consumers remain idempotent).
 */
@Service
public class DlqAdminService {

    private static final Logger log = LoggerFactory.getLogger(DlqAdminService.class);

    public record QueuePair(String key, String mainQueueName, String dlqName) {}

    public record DlqQueueStatus(
            String queueKey,
            String dlqName,
            String mainQueueName,
            int dlqMessageCount,
            int mainQueueMessageCount
    ) {}

    public record DlqMessageDetail(
            String messageId,
            String eventId,
            String eventType,
            String orderId,
            String correlationId,
            String receiveCount,
            String body
    ) {}

    public record ReplayResult(
            String queueKey,
            int attempted,
            int replayed,
            int failed,
            String status,
            Instant replayedAt
    ) {}

    private final SqsClient sqsClient;
    private final ObjectMapper objectMapper;
    private final Map<String, QueuePair> queues = new LinkedHashMap<>();

    public DlqAdminService(SqsClient sqsClient, InventoryProperties props, ObjectMapper objectMapper) {
        this.sqsClient = sqsClient;
        this.objectMapper = objectMapper;
        var m = props.messaging();
        queues.put("inventory", new QueuePair("inventory", m.inventoryQueueName(), m.inventoryDlqName()));
        queues.put("payment", new QueuePair("payment", m.paymentQueueName(), m.paymentDlqName()));
        queues.put("order-status", new QueuePair("order-status", m.orderStatusQueueName(), m.orderStatusDlqName()));
        queues.put("notification", new QueuePair("notification", m.notificationQueueName(), m.notificationDlqName()));
    }

    public List<DlqQueueStatus> getAllStatuses() {
        List<DlqQueueStatus> results = new ArrayList<>();
        for (QueuePair pair : queues.values()) {
            int dlqCount = getApproximateMessageCount(pair.dlqName());
            int mainCount = getApproximateMessageCount(pair.mainQueueName());
            results.add(new DlqQueueStatus(pair.key(), pair.dlqName(), pair.mainQueueName(), dlqCount, mainCount));
        }
        return results;
    }

    public List<DlqMessageDetail> peekMessages(String queueKey, int maxMessages) {
        QueuePair pair = requireQueue(queueKey);
        String dlqUrl = getQueueUrl(pair.dlqName());
        int bounded = Math.max(1, Math.min(maxMessages, 10));

        // VisibilityTimeout=1s lets operators inspect DLQ messages repeatedly without hiding them long.
        List<Message> messages = sqsClient.receiveMessage(ReceiveMessageRequest.builder()
                .queueUrl(dlqUrl)
                .maxNumberOfMessages(bounded)
                .waitTimeSeconds(0)
                .visibilityTimeout(1)
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)
                .messageAttributeNames("All")
                .build()).messages();

        List<DlqMessageDetail> details = new ArrayList<>(messages.size());
        for (Message msg : messages) {
            details.add(parseDetail(msg));
        }
        return details;
    }

    public ReplayResult replay(String queueKey, int maxMessages) {
        QueuePair pair = requireQueue(queueKey);
        String dlqUrl = getQueueUrl(pair.dlqName());
        String mainUrl = getQueueUrl(pair.mainQueueName());
        int target = Math.max(1, Math.min(maxMessages, 100));

        int attempted = 0;
        int replayed = 0;
        int failed = 0;

        while (attempted < target) {
            int batchSize = Math.min(10, target - attempted);
            List<Message> messages = sqsClient.receiveMessage(ReceiveMessageRequest.builder()
                    .queueUrl(dlqUrl)
                    .maxNumberOfMessages(batchSize)
                    .waitTimeSeconds(0)
                    .visibilityTimeout(30)
                    .messageAttributeNames("All")
                    .build()).messages();

            if (messages.isEmpty()) {
                break;
            }

            for (Message msg : messages) {
                attempted++;
                try {
                    Map<String, MessageAttributeValue> attrs = new LinkedHashMap<>(msg.messageAttributes());
                    attrs.put("replayedFromDlq", MessageAttributeValue.builder()
                            .dataType("String").stringValue("true").build());
                    attrs.put("replayedAt", MessageAttributeValue.builder()
                            .dataType("String").stringValue(Instant.now().toString()).build());

                    // Send to main queue FIRST; delete from DLQ ONLY after send succeeds.
                    sqsClient.sendMessage(SendMessageRequest.builder()
                            .queueUrl(mainUrl)
                            .messageBody(msg.body())
                            .messageAttributes(attrs)
                            .build());

                    sqsClient.deleteMessage(DeleteMessageRequest.builder()
                            .queueUrl(dlqUrl)
                            .receiptHandle(msg.receiptHandle())
                            .build());

                    replayed++;
                    log.info("Replayed DLQ message queue={} messageId={} -> {}",
                            queueKey, msg.messageId(), pair.mainQueueName());
                } catch (Exception ex) {
                    failed++;
                    log.error("Failed to replay DLQ message queue={} messageId={}",
                            queueKey, msg.messageId(), ex);
                }
            }
        }

        String status = failed == 0 ? (replayed > 0 ? "COMPLETED" : "NO_MESSAGES") : "PARTIAL_FAILURE";
        return new ReplayResult(queueKey, attempted, replayed, failed, status, Instant.now());
    }

    private DlqMessageDetail parseDetail(Message msg) {
        String eventId = "";
        String eventType = "";
        String orderId = "";
        String correlationId = "";
        try {
            JsonNode root = objectMapper.readTree(msg.body());
            eventId = root.path("eventId").asText("");
            eventType = root.path("eventType").asText("");
            orderId = root.path("aggregateId").asText("");
            correlationId = root.path("correlationId").asText("");
        } catch (Exception ignored) {
            // Leave parsed fields empty for malformed poison-pill payloads
        }
        String receiveCount = msg.attributes()
                .getOrDefault(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, "?");
        return new DlqMessageDetail(
                msg.messageId(), eventId, eventType, orderId, correlationId, receiveCount, msg.body());
    }

    private int getApproximateMessageCount(String queueName) {
        String url = getQueueUrl(queueName);
        var attrs = sqsClient.getQueueAttributes(GetQueueAttributesRequest.builder()
                .queueUrl(url)
                .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES)
                .build()).attributes();
        return Integer.parseInt(attrs.getOrDefault(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, "0"));
    }

    private String getQueueUrl(String queueName) {
        return sqsClient.getQueueUrl(GetQueueUrlRequest.builder().queueName(queueName).build()).queueUrl();
    }

    private QueuePair requireQueue(String queueKey) {
        QueuePair pair = queues.get(queueKey);
        if (pair == null) {
            throw new IllegalArgumentException("Unknown DLQ key: " + queueKey
                    + ". Valid keys: " + queues.keySet());
        }
        return pair;
    }
}
