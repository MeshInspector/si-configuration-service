package io.smileinspector.configservice

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.annotation.Value
import io.micronaut.context.env.Environment
import io.micronaut.runtime.EmbeddedApplication
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertTrue
import software.amazon.awssdk.services.s3.S3AsyncClient
import java.util.concurrent.TimeUnit

@MicronautTest(environments = [Environment.TEST])
class ConfigurationServiceTest(
    private val application: EmbeddedApplication<*>,
    private val s3Client: S3AsyncClient,
    @param:Value("\${aws.s3.bucket-name}") private val bucketName: String,
) : StringSpec({

    "server is running" {
        application.isRunning shouldBe true
    }

    "should create and list bucket" {
        s3Client.createBucket { it.bucket(bucketName) }
            .get(100, TimeUnit.SECONDS)

        val buckets = s3Client.listBuckets().get(100, TimeUnit.SECONDS)
        assertTrue { buckets.buckets().any { it.name() == bucketName } }
    }
})

