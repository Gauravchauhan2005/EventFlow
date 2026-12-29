package com.eventflow.inventory.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.containers.localstack.LocalStackContainer.Service.DYNAMODB;
import static org.testcontainers.containers.localstack.LocalStackContainer.Service.SNS;
import static org.testcontainers.containers.localstack.LocalStackContainer.Service.SQS;

import com.eventflow.inventory.domain.ReservationLineItem;
import com.eventflow.inventory.repository.DynamoDbInventoryRepository;
import com.eventflow.inventory.repository.DynamoDbInventoryRepository.ReleaseOutcome;
import com.eventflow.inventory.repository.DynamoDbInventoryRepository.ReserveOutcome;
import com.eventflow.inventory.service.DlqAdminService;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.CreateTopicRequest;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.CreateQueueRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

@Testcontainers
@SpringBootTest
class InventoryConcurrencyIntegrationTest {

    @Container
    static LocalStackContainer localstack = new LocalStackContainer(
            DockerImageName.parse("localstack/localstack:3.8"))
            .withServices(DYNAMODB, SNS, SQS);

    static String topicArn;
    static String invQueueUrl;
    static String invDlqUrl;

    @BeforeAll
    static void bootstrapAws() {
        var creds = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(localstack.getAccessKey(), localstack.getSecretKey()));
        var region = Region.of(localstack.getRegion());

        try (DynamoDbClient ddb = DynamoDbClient.builder()
                .endpointOverride(localstack.getEndpointOverride(DYNAMODB))
                .region(region).credentialsProvider(creds).build();
             SnsClient sns = SnsClient.builder()
                     .endpointOverride(localstack.getEndpointOverride(SNS))
                     .region(region).credentialsProvider(creds).build();
             SqsClient sqs = SqsClient.builder()
                     .endpointOverride(localstack.getEndpointOverride(SQS))
                     .region(region).credentialsProvider(creds).build()) {

            ddb.createTable(CreateTableRequest.builder()
                    .tableName("InventoryTable")
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(AttributeDefinition.builder().attributeName("sku").attributeType(ScalarAttributeType.S).build())
                    .keySchema(KeySchemaElement.builder().attributeName("sku").keyType(KeyType.HASH).build())
                    .build());

            ddb.createTable(CreateTableRequest.builder()
                    .tableName("InventoryReservationsTable")
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(AttributeDefinition.builder().attributeName("orderId").attributeType(ScalarAttributeType.S).build())
                    .keySchema(KeySchemaElement.builder().attributeName("orderId").keyType(KeyType.HASH).build())
                    .build());

            ddb.createTable(CreateTableRequest.builder()
                    .tableName("ProcessedEventsTable")
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(AttributeDefinition.builder().attributeName("consumerEventKey").attributeType(ScalarAttributeType.S).build())
                    .keySchema(KeySchemaElement.builder().attributeName("consumerEventKey").keyType(KeyType.HASH).build())
                    .build());

            seedSku(ddb, "SKU-FLASH-999", 5);
            seedSku(ddb, "SKU-COMP-1", 10);
            seedSku(ddb, "SKU-DUP-1", 10);

            topicArn = sns.createTopic(CreateTopicRequest.builder().name("eventflow-order-events").build()).topicArn();

            for (String name : List.of(
                    "inventory-order-events-queue", "inventory-order-events-dlq",
                    "payment-inventory-events-queue", "payment-inventory-events-dlq",
                    "order-status-events-queue", "order-status-events-dlq",
                    "notification-terminal-events-queue", "notification-terminal-events-dlq")) {
                String url = sqs.createQueue(CreateQueueRequest.builder().queueName(name).build()).queueUrl();
                if (name.equals("inventory-order-events-queue")) invQueueUrl = url;
                if (name.equals("inventory-order-events-dlq")) invDlqUrl = url;
            }
        }
    }

    private static void seedSku(DynamoDbClient ddb, String sku, int qty) {
        ddb.putItem(PutItemRequest.builder()
                .tableName("InventoryTable")
                .item(Map.of(
                        "sku", AttributeValue.builder().s(sku).build(),
                        "productName", AttributeValue.builder().s("Test " + sku).build(),
                        "priceCents", AttributeValue.builder().n("2900").build(),
                        "currency", AttributeValue.builder().s("USD").build(),
                        "availableQty", AttributeValue.builder().n(Integer.toString(qty)).build(),
                        "reservedQty", AttributeValue.builder().n("0").build(),
                        "version", AttributeValue.builder().n("1").build()
                )).build());
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("eventflow.aws.endpoint", () -> localstack.getEndpointOverride(DYNAMODB).toString());
        r.add("eventflow.aws.region", localstack::getRegion);
        r.add("eventflow.aws.access-key-id", localstack::getAccessKey);
        r.add("eventflow.aws.secret-access-key", localstack::getSecretKey);
        r.add("eventflow.messaging.order-events-topic-arn", () -> topicArn);
        r.add("eventflow.messaging.sqs-listener-enabled", () -> "false");
        r.add("spring.cloud.aws.sqs.endpoint", () -> localstack.getEndpointOverride(SQS).toString());
        r.add("spring.cloud.aws.sns.endpoint", () -> localstack.getEndpointOverride(SNS).toString());
    }

    @Autowired
    private DynamoDbInventoryRepository repository;

    @Autowired
    private DlqAdminService dlqAdminService;

    @Autowired
    private SqsClient sqsClient;

    @Test
    void fiftyConcurrentReservationsForFiveUnitsNeverOversell() throws Exception {
        int threads = 50;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger reserved = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                String orderId = "ORD-CONC-" + i;
                pool.submit(() -> {
                    try {
                        start.await();
                        ReserveOutcome outcome = repository.reserveAtomically(
                                orderId,
                                List.of(new ReservationLineItem("SKU-FLASH-999", 1)),
                                "corr-" + orderId
                        );
                        if (outcome == ReserveOutcome.RESERVED) {
                            reserved.incrementAndGet();
                        } else if (outcome == ReserveOutcome.INSUFFICIENT_STOCK) {
                            insufficient.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            done.await();
        }

        assertThat(reserved.get()).isEqualTo(5);
        assertThat(insufficient.get()).isEqualTo(45);

        var finalStock = repository.findBySku("SKU-FLASH-999").orElseThrow();
        assertThat(finalStock.availableQty()).isEqualTo(0);
        assertThat(finalStock.reservedQty()).isEqualTo(5);
    }

    @Test
    void duplicateOrderCreatedDoesNotDoubleReserveStock() {
        var first = repository.reserveAtomically(
                "ORD-DUP-CHECK", List.of(new ReservationLineItem("SKU-DUP-1", 3)), "corr-dup");
        var second = repository.reserveAtomically(
                "ORD-DUP-CHECK", List.of(new ReservationLineItem("SKU-DUP-1", 3)), "corr-dup");

        assertThat(first).isEqualTo(ReserveOutcome.RESERVED);
        assertThat(second).isEqualTo(ReserveOutcome.ALREADY_RESERVED);

        var stock = repository.findBySku("SKU-DUP-1").orElseThrow();
        assertThat(stock.availableQty()).isEqualTo(7);
        assertThat(stock.reservedQty()).isEqualTo(3);
    }

    @Test
    void duplicatePaymentFailedDoesNotDoubleReleaseStock() {
        assertThat(repository.reserveAtomically(
                "ORD-COMP-CHECK", List.of(new ReservationLineItem("SKU-COMP-1", 4)), "corr-comp"))
                .isEqualTo(ReserveOutcome.RESERVED);

        assertThat(repository.releaseReservationAtomically("ORD-COMP-CHECK"))
                .isEqualTo(ReleaseOutcome.RELEASED);
        assertThat(repository.releaseReservationAtomically("ORD-COMP-CHECK"))
                .isEqualTo(ReleaseOutcome.ALREADY_RELEASED_OR_NOT_FOUND);

        var stock = repository.findBySku("SKU-COMP-1").orElseThrow();
        assertThat(stock.availableQty()).isEqualTo(10);
        assertThat(stock.reservedQty()).isEqualTo(0);
    }

    @Test
    void dlqReplayMovesMessageSafelyBackToMainQueue() {
        String payload = """
                {"eventId":"evt-dlq-1","eventType":"OrderCreated","aggregateId":"ORD-DLQ-1","correlationId":"corr-dlq"}
                """;
        sqsClient.sendMessage(SendMessageRequest.builder()
                .queueUrl(invDlqUrl)
                .messageBody(payload)
                .build());

        var result = dlqAdminService.replay("inventory", 10);
        assertThat(result.replayed()).isEqualTo(1);
        assertThat(result.failed()).isEqualTo(0);
        assertThat(result.status()).isEqualTo("COMPLETED");

        var mainMsgs = sqsClient.receiveMessage(ReceiveMessageRequest.builder()
                .queueUrl(invQueueUrl).maxNumberOfMessages(5).waitTimeSeconds(1).build()).messages();
        assertThat(mainMsgs).hasSize(1);
        assertThat(mainMsgs.getFirst().body()).contains("ORD-DLQ-1");
    }
}
