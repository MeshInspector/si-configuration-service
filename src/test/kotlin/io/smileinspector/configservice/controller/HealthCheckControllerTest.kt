package io.smileinspector.configservice.controller

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.annotation.Value
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.configservice.dto.HealthCheckResponseDto
import io.smileinspector.configservice.s3.S3TestContainer
import kotlinx.coroutines.future.await
import software.amazon.awssdk.services.s3.S3AsyncClient

@MicronautTest(transactional = false, environments = [Environment.TEST])
class HealthCheckControllerTest(
    @param:Client("/") val client: HttpClient,
    private val s3Client: S3AsyncClient,
    @param:Value("\${aws.s3.bucket-name}") private val bucketName: String,
) : StringSpec() {

    companion object {
        private val s3TestContainer = S3TestContainer()

        init {
            s3TestContainer.start()
        }
    }

    init {
        "returns OK to /status" {
            val response = client.toBlocking().exchange("/status", HealthCheckResponseDto::class.java)
            val body = response.body()

            response.status() shouldBe HttpStatus.OK
            body.status shouldBe "UP"
            body.message shouldBe "OK"
            body.application shouldBe "configuration-service"
        }

        "returns UP to /v1/configurations/health when the database and S3 answer" {
            s3Client.createBucket { it.bucket(bucketName) }.await()

            val response = client.toBlocking().exchange("/v1/configurations/health", HealthCheckResponseDto::class.java)

            response.status() shouldBe HttpStatus.OK
            response.body().status shouldBe "UP"
        }
    }
}
