package com.eventflow.notification.config;

import java.net.URI;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;

@Configuration
public class AwsConfig {
    @Bean
    public StaticCredentialsProvider awsCredentialsProvider(NotificationProperties props) {
        return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(props.aws().accessKeyId(), props.aws().secretAccessKey()));
    }

    @Bean
    public DynamoDbClient dynamoDbClient(NotificationProperties props, StaticCredentialsProvider creds) {
        var b = DynamoDbClient.builder().region(Region.of(props.aws().region())).credentialsProvider(creds);
        if (StringUtils.hasText(props.aws().endpoint())) b.endpointOverride(URI.create(props.aws().endpoint()));
        return b.build();
    }

    @Bean
    public SqsAsyncClient sqsAsyncClient(NotificationProperties props, StaticCredentialsProvider creds) {
        var b = SqsAsyncClient.builder().region(Region.of(props.aws().region())).credentialsProvider(creds);
        if (StringUtils.hasText(props.aws().endpoint())) b.endpointOverride(URI.create(props.aws().endpoint()));
        return b.build();
    }
}
