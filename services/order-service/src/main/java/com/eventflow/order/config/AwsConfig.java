package com.eventflow.order.config;

import java.net.URI;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.SnsClientBuilder;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.SqsAsyncClientBuilder;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.SqsClientBuilder;

@Configuration
public class AwsConfig {

    @Bean
    public StaticCredentialsProvider awsCredentialsProvider(OrderProperties props) {
        return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(props.aws().accessKeyId(), props.aws().secretAccessKey())
        );
    }

    @Bean
    public DynamoDbClient dynamoDbClient(OrderProperties props, StaticCredentialsProvider credentialsProvider) {
        DynamoDbClientBuilder builder = DynamoDbClient.builder()
                .region(Region.of(props.aws().region()))
                .credentialsProvider(credentialsProvider);
        if (StringUtils.hasText(props.aws().endpoint())) {
            builder.endpointOverride(URI.create(props.aws().endpoint()));
        }
        return builder.build();
    }

    @Bean
    public SnsClient snsClient(OrderProperties props, StaticCredentialsProvider credentialsProvider) {
        SnsClientBuilder builder = SnsClient.builder()
                .region(Region.of(props.aws().region()))
                .credentialsProvider(credentialsProvider);
        if (StringUtils.hasText(props.aws().endpoint())) {
            builder.endpointOverride(URI.create(props.aws().endpoint()));
        }
        return builder.build();
    }

    @Bean
    public SqsClient sqsClient(OrderProperties props, StaticCredentialsProvider credentialsProvider) {
        SqsClientBuilder builder = SqsClient.builder()
                .region(Region.of(props.aws().region()))
                .credentialsProvider(credentialsProvider);
        if (StringUtils.hasText(props.aws().endpoint())) {
            builder.endpointOverride(URI.create(props.aws().endpoint()));
        }
        return builder.build();
    }

    @Bean
    public SqsAsyncClient sqsAsyncClient(OrderProperties props, StaticCredentialsProvider credentialsProvider) {
        SqsAsyncClientBuilder builder = SqsAsyncClient.builder()
                .region(Region.of(props.aws().region()))
                .credentialsProvider(credentialsProvider);
        if (StringUtils.hasText(props.aws().endpoint())) {
            builder.endpointOverride(URI.create(props.aws().endpoint()));
        }
        return builder.build();
    }
}
