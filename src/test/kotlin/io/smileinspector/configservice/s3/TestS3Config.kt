package io.smileinspector.configservice.s3

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Replaces
import jakarta.inject.Singleton
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3AsyncClient
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI

@Factory
class TestS3Config(
    @param:Property(name = "s3.endpoint", defaultValue = "http://localhost:4566") private val endpoint: String,
    @param:Property(name = "aws.region", defaultValue = "us-east-1") protected val regionName: String,
    @param:Property(name = "aws.access-key", defaultValue = "test") private val accessKey: String,
    @param:Property(name = "aws.secret-key", defaultValue = "test") private val secretKey: String
) {

    @Replaces(bean = S3AsyncClient::class)
    @Singleton
    fun s3AsyncClient(
        region: Region,
        credentialsProvider: AwsCredentialsProvider
    ): S3AsyncClient {
        return S3AsyncClient.builder()
            .region(region)
            .endpointOverride(URI.create(endpoint))
            .forcePathStyle(true)
            .credentialsProvider(credentialsProvider)
            .build()
    }

    @Replaces(bean = S3Presigner::class)
    @Singleton
    fun s3Presigner(
        region: Region,
        credentialsProvider: AwsCredentialsProvider,
    ): S3Presigner {
        return S3Presigner.builder()
            .region(region)
            .endpointOverride(URI.create(endpoint))
            .credentialsProvider(credentialsProvider)
            .build()
    }
}
