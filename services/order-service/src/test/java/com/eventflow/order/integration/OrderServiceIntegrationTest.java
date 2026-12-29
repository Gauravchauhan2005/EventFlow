package com.eventflow.order.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.containers.localstack.LocalStackContainer.Service.DYNAMODB;
import static org.testcontainers.containers.localstack.LocalStackContainer.Service.SNS;
import static org.testcontainers.containers.localstack.LocalStackContainer.Service.SQS;

import com.eventflow.order.domain.OrderStatus;
import com.eventflow.order.dto.CreateOrderRequest;
import com.eventflow.order.dto.OrderItemRequest;
import com.eventflow.order.service.OrderService;
import java.time.Instant;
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
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.Projection;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.CreateTopicRequest;

@Testcontainers
@SpringBootTest
class OrderServiceIntegrationTest {

    @Container
    static LocalStackContainer localstack = new LocalStackContainer(
            DockerImageName.parse("localstack/localstack:3.8"))
            .withServices(DYNAMODB, SNS, SQS);

    static String topicArn;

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
                     .region(region).credentialsProvider(creds).build()) {

            ddb.createTable(CreateTableRequest.builder()
                    .tableName("OrdersTable")
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(
                            AttributeDefinition.builder().attributeName("orderId").attributeType(ScalarAttributeType.S).build(),
                            AttributeDefinition.builder().attributeName("status").attributeType(ScalarAttributeType.S).build(),
                            AttributeDefinition.builder().attributeName("createdAt").attributeType(ScalarAttributeType.S).build(),
                            AttributeDefinition.builder().attributeName("entityType").attributeType(ScalarAttributeType.S).build())
                    .keySchema(KeySchemaElement.builder().attributeName("orderId").keyType(KeyType.HASH).build())
                    .globalSecondaryIndexes(
                            GlobalSecondaryIndex.builder()
                                    .indexName("StatusCreatedAtIndex")
                                    .keySchema(
                                            KeySchemaElement.builder().attributeName("status").keyType(KeyType.HASH).build(),
                                            KeySchemaElement.builder().attributeName("createdAt").keyType(KeyType.RANGE).build())
                                    .projection(Projection.builder().projectionType(ProjectionType.ALL).build())
                                    .build(),
                            GlobalSecondaryIndex.builder()
                                    .indexName("OrdersByTimeIndex")
                                    .keySchema(
                                            KeySchemaElement.builder().attributeName("entityType").keyType(KeyType.HASH).build(),
                                            KeySchemaElement.builder().attributeName("createdAt").keyType(KeyType.RANGE).build())
                                    .projection(Projection.builder().projectionType(ProjectionType.ALL).build())
                                    .build())
                    .build());

            ddb.createTable(CreateTableRequest.builder()
                    .tableName("InventoryTable")
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(AttributeDefinition.builder().attributeName("sku").attributeType(ScalarAttributeType.S).build())
                    .keySchema(KeySchemaElement.builder().attributeName("sku").keyType(KeyType.HASH).build())
                    .build());

            ddb.createTable(CreateTableRequest.builder()
                    .tableName("IdempotencyTable")
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(AttributeDefinition.builder().attributeName("idempotencyKey").attributeType(ScalarAttributeType.S).build())
                    .keySchema(KeySchemaElement.builder().attributeName("idempotencyKey").keyType(KeyType.HASH).build())
                    .build());

            ddb.createTable(CreateTableRequest.builder()
                    .tableName("ProcessedEventsTable")
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(AttributeDefinition.builder().attributeName("consumerEventKey").attributeType(ScalarAttributeType.S).build())
                    .keySchema(KeySchemaElement.builder().attributeName("consumerEventKey").keyType(KeyType.HASH).build())
                    .build());

            ddb.putItem(PutItemRequest.builder()
                    .tableName("InventoryTable")
                    .item(Map.of(
                            "sku", AttributeValue.builder().s("SKU-TEST-1").build(),
                            "productName", AttributeValue.builder().s("Test Mechanical Keyboard").build(),
                            "priceCents", AttributeValue.builder().n("15000").build(),
                            "currency", AttributeValue.builder().s("USD").build(),
                            "availableQty", AttributeValue.builder().n("10").build(),
                            "reservedQty", AttributeValue.builder().n("0").build()
                    )).build());

            topicArn = sns.createTopic(CreateTopicRequest.builder().name("eventflow-order-events").build()).topicArn();
        }
    }

    @DynamicPropertySource
    static void configureProps(DynamicPropertyRegistry registry) {
        registry.add("eventflow.aws.endpoint", () -> localstack.getEndpointOverride(DYNAMODB).toString());
        registry.add("eventflow.aws.region", localstack::getRegion);
        registry.add("eventflow.aws.access-key-id", localstack::getAccessKey);
        registry.add("eventflow.aws.secret-access-key", localstack::getSecretKey);
        registry.add("eventflow.messaging.order-events-topic-arn", () -> topicArn);
        registry.add("eventflow.messaging.sqs-listener-enabled", () -> "false");
        registry.add("spring.cloud.aws.sqs.endpoint", () -> localstack.getEndpointOverride(SQS).toString());
        registry.add("spring.cloud.aws.sns.endpoint", () -> localstack.getEndpointOverride(SNS).toString());
    }

    @Autowired
    private OrderService orderService;

    @Autowired
    private DynamoDbClient dynamoDbClient;

    @Test
    void concurrentDuplicateIdempotencyKeysCreateExactlyOneOrder() throws Exception {
        CreateOrderRequest req = new CreateOrderRequest("cust-conc", List.of(new OrderItemRequest("SKU-TEST-1", 1)));
        String key = "idem-concurrent-test";
        int threads = 10;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger conflictOrReplayCount = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        var res = orderService.createOrder(req, key, "corr-" + Thread.currentThread().getId());
                        if (!res.replayed()) {
                            createdCount.incrementAndGet();
                        } else {
                            conflictOrReplayCount.incrementAndGet();
                        }
                    } catch (Exception ex) {
                        conflictOrReplayCount.incrementAndGet();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            done.await();
        }

        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(conflictOrReplayCount.get()).isEqualTo(threads - 1);
    }

    @Test
    void expiredIdempotencyKeyCanBeReusedEvenBeforeAsyncTtlDeletion() {
        String key = "idem-expired-ttl-lag";
        long expiredEpoch = Instant.now().minusSeconds(600).getEpochSecond();

        dynamoDbClient.putItem(PutItemRequest.builder()
                .tableName("IdempotencyTable")
                .item(Map.of(
                        "idempotencyKey", AttributeValue.builder().s(key).build(),
                        "requestHash", AttributeValue.builder().s("old-hash").build(),
                        "status", AttributeValue.builder().s("COMPLETED").build(),
                        "orderId", AttributeValue.builder().s("ORD-OLD").build(),
                        "expiresAt", AttributeValue.builder().n(Long.toString(expiredEpoch)).build(),
                        "createdAt", AttributeValue.builder().s(Instant.now().minusSeconds(3600).toString()).build()
                )).build());

        var result = orderService.createOrder(
                new CreateOrderRequest("cust-ttl", List.of(new OrderItemRequest("SKU-TEST-1", 2))),
                key,
                "corr-ttl"
        );

        assertThat(result.replayed()).isFalse();
        assertThat(result.response().status()).isEqualTo(OrderStatus.PENDING);
        assertThat(result.response().totalAmountCents()).isEqualTo(30000L);
    }
}
