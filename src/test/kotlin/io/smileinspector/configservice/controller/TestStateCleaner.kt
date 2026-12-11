package io.smileinspector.configservice.controller

import io.micronaut.context.annotation.Value
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Singleton
import software.amazon.awssdk.services.s3.S3AsyncClient
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

@Singleton
open class TestStateCleaner(
    private val dataSource: DataSource,
    private val s3Client: S3AsyncClient,
    @param:Value("\${aws.s3.bucket-name}") private val bucketName: String,
) {

    @Transactional
    open fun resetState() {
        ensureBucketExists()
        cleanupS3Objects()
        truncateConfigurations()
    }

    private fun ensureBucketExists() {
        runCatching {
            s3Client.createBucket { it.bucket(bucketName) }
                .get(10, TimeUnit.SECONDS)
        }
    }

    private fun cleanupS3Objects() {
        s3Client.listObjectsV2 { builder ->
            builder.bucket(bucketName)
        }.get(10, TimeUnit.SECONDS)
            .contents()
            .forEach { item ->
                s3Client.deleteObject(
                    DeleteObjectRequest.builder()
                        .bucket(bucketName)
                        .key(item.key())
                        .build()
                ).get(10, TimeUnit.SECONDS)
            }
    }

    private fun truncateConfigurations() {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    "TRUNCATE TABLE configurations, effective_configurations, configuration_sets RESTART IDENTITY"
                )
            }
        }
    }
}
