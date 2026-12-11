package io.smileinspector.configservice.controller

import com.fasterxml.jackson.databind.ObjectMapper
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.micronaut.context.annotation.Value
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.configservice.dto.BULK_CONFIGURATION_MAX_ITEMS
import io.smileinspector.configservice.dto.BulkConfigurationItemDto
import io.smileinspector.configservice.dto.BulkConfigurationKind
import io.smileinspector.configservice.dto.BulkConfigurationRequestDto
import io.smileinspector.configservice.dto.BulkConfigurationResponseDto
import io.smileinspector.configservice.dto.CompleteUploadRequestDto
import io.smileinspector.configservice.dto.ConfigurationResponseDto
import io.smileinspector.configservice.dto.CreateConfigurationRequestDto
import io.smileinspector.configservice.dto.InitiateUploadResponseDto
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.postgres.PostgresTestContainer
import io.smileinspector.configservice.s3.S3TestContainer
import software.amazon.awssdk.core.async.AsyncRequestBody
import software.amazon.awssdk.services.s3.S3AsyncClient
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

@MicronautTest(transactional = false, environments = [Environment.TEST])
class BulkConfigurationControllerTest(
    @param:Client("/") private val client: HttpClient,
    private val s3Client: S3AsyncClient,
    private val testStateCleaner: TestStateCleaner,
    @param:Value("\${aws.s3.bucket-name}") private val bucketName: String,
) : StringSpec() {

    companion object {
        private val postgresContainer = PostgresTestContainer()
        private val s3TestContainer = S3TestContainer()

        private const val VERSION = "1.0.0.0"
        private val CURRENT_USER_UID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")

        init {
            postgresContainer.start()
            s3TestContainer.start()
        }
    }

    init {
        beforeEach { testStateCleaner.resetState() }
        afterEach { testStateCleaner.resetState() }

        "POST bulk resolves effective and exact items in request order" {
            createConfigViaUpload("bulkApp", "manifest.json", body = """{"a":1}""")
            createConfigViaUpload(
                "bulkApp", "manifest.json", body = """{"b":2}""",
                type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )
            createConfigViaUpload("bulkApp", "UserTheme.json", version = "1.2.0.0")
            val exact = createConfigViaUpload("bulkApp", "IconsDiff.zip", body = "zip", mimeType = "application/zip")

            val items = listOf(
                effective("bulkApp", "manifest.json", "v1.5.0.0"),
                exact(exact.uid),
                effective("bulkApp", "UserTheme.json", "1.5.0.0"),
            )
            val results = bulk(items).items

            results.map { it.status } shouldBe listOf(200, 200, 200)
            results.map { it.request } shouldBe items
            results[0].effective!!.sources.map { it.type } shouldBe listOf("default", "user")
            results[0].effective!!.strategy shouldBe "json-merge"
            results[1].configuration!!.uid shouldBe exact.uid
            results[1].configuration!!.downloadUrl.isNotBlank() shouldBe true
            results[2].effective!!.sources.single().version shouldBe "1.2.0.0"
        }

        "POST bulk reports per-item failures without failing the whole request" {
            createConfigViaUpload("bulkApp", "AppConfigDiff.json")

            val results = bulk(
                listOf(
                    effective("bulkApp", "AppConfigDiff.json", VERSION),
                    effective("bulkApp", "missing.json", VERSION),
                    exact(UUID.randomUUID()),
                    effective("bulkApp", "AppConfigDiff.json", "not-a-version"),
                    BulkConfigurationItemDto(type = BulkConfigurationKind.EXACT),
                    BulkConfigurationItemDto(type = BulkConfigurationKind.EFFECTIVE, appName = "bulkApp"),
                )
            ).items

            results.map { it.status } shouldBe listOf(200, 404, 404, 400, 400, 400)
            results[0].effective!!.configName shouldBe "AppConfigDiff.json"
            results.drop(1).forEach { it.effective shouldBe null; it.configuration shouldBe null }
            results[4].error!! shouldContain "uid"
            results[5].error!! shouldContain "configName"
        }

        "POST bulk accepts lowercase type values in raw JSON" {
            createConfigViaUpload("bulkApp", "SquareLogo.svg", body = "<svg/>", mimeType = "image/svg+xml")

            val body = """{"items":[{"type":"effective","appName":"bulkApp","configName":"SquareLogo.svg","maxVersion":"v1.0.0.0"}]}"""
            val response = client.toBlocking().exchange(
                HttpRequest.POST("/v1/configurations/bulk", body).contentType(MediaType.APPLICATION_JSON_TYPE),
                String::class.java,
            )

            response.status shouldBe HttpStatus.OK
            val json = ObjectMapper().readTree(response.body()!!)
            json["items"][0]["status"].asInt() shouldBe 200
            json["items"][0]["request"]["type"].asText() shouldBe "effective"
            json["items"][0]["effective"]["mimeType"].asText() shouldBe "image/svg+xml"
        }

        "POST bulk rejects an empty item list" {
            val ex = shouldThrow<HttpClientResponseException> { bulk(emptyList()) }
            ex.status shouldBe HttpStatus.BAD_REQUEST
        }

        "POST bulk rejects more items than the limit" {
            val items = List(BULK_CONFIGURATION_MAX_ITEMS + 1) { exact(UUID.randomUUID()) }
            val ex = shouldThrow<HttpClientResponseException> { bulk(items) }
            ex.status shouldBe HttpStatus.BAD_REQUEST
        }

        "POST bulk rejects an unknown item type" {
            val body = """{"items":[{"type":"latest","uid":"${UUID.randomUUID()}"}]}"""
            val ex = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/configurations/bulk", body).contentType(MediaType.APPLICATION_JSON_TYPE),
                    String::class.java,
                )
            }
            ex.status shouldBe HttpStatus.BAD_REQUEST
        }
    }

    private fun effective(appName: String, configName: String, maxVersion: String, userUid: UUID? = null) =
        BulkConfigurationItemDto(
            type = BulkConfigurationKind.EFFECTIVE,
            appName = appName,
            configName = configName,
            maxVersion = maxVersion,
            userUid = userUid,
        )

    private fun exact(uid: UUID) = BulkConfigurationItemDto(type = BulkConfigurationKind.EXACT, uid = uid)

    private fun bulk(items: List<BulkConfigurationItemDto>): BulkConfigurationResponseDto =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/configurations/bulk", BulkConfigurationRequestDto(items)),
            BulkConfigurationResponseDto::class.java,
        ).body()!!

    private fun createConfigViaUpload(
        appName: String,
        configName: String,
        version: String = VERSION,
        body: String = """{"key":"value"}""",
        mimeType: String = "application/json",
        type: ConfigurationType = ConfigurationType.DEFAULT,
        accountUid: UUID? = null,
        userUid: UUID? = null,
    ): ConfigurationResponseDto {
        val initResponse = client.toBlocking().exchange(
            HttpRequest.POST(
                "/v1/configurations/uploads/presigned-urls",
                CreateConfigurationRequestDto(
                    appName = appName,
                    configName = configName,
                    version = version,
                    mimeType = mimeType,
                    type = type,
                    accountUid = accountUid,
                    userUid = userUid,
                )
            ),
            InitiateUploadResponseDto::class.java
        ).body()!!
        val s3key = decodeS3Key(initResponse.uploadToken)
        putToS3(s3key, body.toByteArray(), mimeType)
        return client.toBlocking().exchange(
            HttpRequest.POST("/v1/configurations/uploads/complete", CompleteUploadRequestDto(initResponse.uploadToken)),
            ConfigurationResponseDto::class.java
        ).body()!!
    }

    private fun decodeS3Key(uploadToken: String): String {
        val payloadJson = String(Base64.getUrlDecoder().decode(uploadToken.substringBefore(".")))
        return ObjectMapper().readTree(payloadJson)["s3key"].asText()
    }

    private fun putToS3(s3key: String, content: ByteArray, contentType: String) {
        s3Client.putObject(
            { it.bucket(bucketName).key(s3key).contentType(contentType) },
            AsyncRequestBody.fromBytes(content)
        ).get(10, TimeUnit.SECONDS)
    }
}
