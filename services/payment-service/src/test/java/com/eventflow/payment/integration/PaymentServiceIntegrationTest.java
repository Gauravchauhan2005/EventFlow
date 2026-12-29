package com.eventflow.payment.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.containers.localstack.LocalStackContainer.Service.SNS;
import static org.testcontainers.containers.localstack.LocalStackContainer.Service.SQS;

import com.eventflow.payment.domain.DomainEvent;
import com.eventflow.payment.messaging.OutboxRelayScheduler;
import com.eventflow.payment.repository.OutboxEventRepository;
import com.eventflow.payment.repository.PaymentAttemptRepository;
import com.eventflow.payment.repository.PaymentRepository;
import com.eventflow.payment.service.PaymentService;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.CreateTopicRequest;

@Testcontainers
@SpringBootTest
class PaymentServiceIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("eventflow_payments")
            .withUsername("eventflow")
            .withPassword("eventflow_test")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("../../infra/postgres/init/01-schema.sql"),
                    "/docker-entrypoint-initdb.d/01-schema.sql");

    @Container
    static LocalStackContainer localstack = new LocalStackContainer(
            DockerImageName.parse("localstack/localstack:3.8"))
            .withServices(SNS, SQS);

    static String topicArn;

    @BeforeAll
    static void bootstrapSns() {
        var creds = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(localstack.getAccessKey(), localstack.getSecretKey()));
        try (SnsClient sns = SnsClient.builder()
                .endpointOverride(localstack.getEndpointOverride(SNS))
                .region(Region.of(localstack.getRegion()))
                .credentialsProvider(creds).build()) {
            topicArn = sns.createTopic(CreateTopicRequest.builder().name("eventflow-order-events").build()).topicArn();
        }
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("eventflow.aws.endpoint", () -> localstack.getEndpointOverride(SNS).toString());
        r.add("eventflow.aws.region", localstack::getRegion);
        r.add("eventflow.aws.access-key-id", localstack::getAccessKey);
        r.add("eventflow.aws.secret-access-key", localstack::getSecretKey);
        r.add("eventflow.messaging.order-events-topic-arn", () -> topicArn);
        r.add("eventflow.messaging.sqs-listener-enabled", () -> "false");
        r.add("eventflow.messaging.outbox-relay-enabled", () -> "false");
        r.add("eventflow.simulation.initial-backoff-ms", () -> "10");
        r.add("spring.cloud.aws.sqs.endpoint", () -> localstack.getEndpointOverride(SQS).toString());
        r.add("spring.cloud.aws.sns.endpoint", () -> localstack.getEndpointOverride(SNS).toString());
    }

    @Autowired
    private PaymentService paymentService;
    @Autowired
    private PaymentRepository paymentRepository;
    @Autowired
    private PaymentAttemptRepository attemptRepository;
    @Autowired
    private OutboxEventRepository outboxRepository;
    @Autowired
    private OutboxRelayScheduler outboxRelayScheduler;

    @Test
    void succeedsWritesOutboxAndRelaysToSns() {
        var event = new DomainEvent(
                "evt-pay-ok-1", "InventoryReserved", "ORD-PAY-1", "corr-p1", Instant.now(), 1,
                Map.of("customerId", "cust-good", "totalAmountCents", 14900, "currency", "USD"));

        var payment = paymentService.processInventoryReserved(event);
        assertThat(payment.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(payment.getTransactionRef()).isEqualTo("TXN-ORD-PAY-1");
        assertThat(payment.getAttemptCount()).isEqualTo(1);
        assertThat(outboxRepository.countByStatus("PENDING")).isGreaterThanOrEqualTo(1);

        int relayed = outboxRelayScheduler.relayPendingEvents();
        assertThat(relayed).isGreaterThanOrEqualTo(1);
        assertThat(outboxRepository.countByStatus("PENDING")).isEqualTo(0);
    }

    @Test
    void duplicateInventoryReservedEventChargesOnlyOnce() {
        var event = new DomainEvent(
                "evt-pay-dup-1", "InventoryReserved", "ORD-PAY-DUP", "corr-pd", Instant.now(), 1,
                Map.of("customerId", "cust-good", "totalAmountCents", 7900, "currency", "USD"));

        var first = paymentService.processInventoryReserved(event);
        var second = paymentService.processInventoryReserved(event);

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(paymentRepository.findByOrderId("ORD-PAY-DUP")).isPresent();
        assertThat(attemptRepository.findByPaymentIdOrderByAttemptNumberAsc(first.getId())).hasSize(1);
    }

    @Test
    void permanentDeclineFailsImmediatelyWithoutWastingRetries() {
        var event = new DomainEvent(
                "evt-pay-dec-1", "InventoryReserved", "ORD-PAY-DEC", "corr-dec", Instant.now(), 1,
                Map.of("customerId", "cust-decline", "totalAmountCents", 25000, "currency", "USD"));

        var payment = paymentService.processInventoryReserved(event);
        assertThat(payment.getStatus()).isEqualTo("FAILED_PERMANENT");
        assertThat(payment.getFailureCode()).isEqualTo("CARD_DECLINED");
        assertThat(payment.getAttemptCount()).isEqualTo(1);
    }

    @Test
    void flakyGatewayRetriesWithBackoffAndSucceedsOnSecondAttempt() {
        var event = new DomainEvent(
                "evt-pay-flaky-1", "InventoryReserved", "ORD-PAY-FLAKY", "corr-flaky", Instant.now(), 1,
                Map.of("customerId", "cust-flaky", "totalAmountCents", 9900, "currency", "USD"));

        var payment = paymentService.processInventoryReserved(event);
        assertThat(payment.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(payment.getAttemptCount()).isEqualTo(2);

        var attempts = attemptRepository.findByPaymentIdOrderByAttemptNumberAsc(payment.getId());
        assertThat(attempts).hasSize(2);
        assertThat(attempts.get(0).getOutcome()).isEqualTo("RETRYABLE_ERROR");
        assertThat(attempts.get(1).getOutcome()).isEqualTo("SUCCEEDED");
    }

    @Test
    void persistentTimeoutExhaustsThreeRetriesAndFailsPermanently() {
        var event = new DomainEvent(
                "evt-pay-to-1", "InventoryReserved", "ORD-PAY-TO", "corr-to", Instant.now(), 1,
                Map.of("customerId", "cust-timeout", "totalAmountCents", 5000, "currency", "USD"));

        var payment = paymentService.processInventoryReserved(event);
        assertThat(payment.getStatus()).isEqualTo("FAILED_PERMANENT");
        assertThat(payment.getFailureCode()).isEqualTo("GATEWAY_TIMEOUT");
        assertThat(payment.getAttemptCount()).isEqualTo(3);
    }
}
