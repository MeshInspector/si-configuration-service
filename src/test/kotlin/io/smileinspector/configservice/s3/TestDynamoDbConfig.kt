package io.smileinspector.configservice.s3

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Replaces
import jakarta.inject.Singleton
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient
import java.net.URI

@Factory
class TestDynamoDbConfig(
    @param:Property(name = "dynamodb.endpoint", defaultValue = "http://localhost:4566") private val endpoint: String,
) {

    @Replaces(bean = DynamoDbAsyncClient::class)
    @Singleton
    fun dynamoDbAsyncClient(
        region: Region,
        credentialsProvider: AwsCredentialsProvider,
    ): DynamoDbAsyncClient = DynamoDbAsyncClient.builder()
        .region(region)
        .endpointOverride(URI.create(endpoint))
        .credentialsProvider(credentialsProvider)
        .build()
}
