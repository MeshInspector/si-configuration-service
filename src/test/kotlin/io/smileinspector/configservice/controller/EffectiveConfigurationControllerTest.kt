package io.smileinspector.configservice.controller

import com.fasterxml.jackson.databind.ObjectMapper
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.annotation.Value
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.configservice.dto.CompleteUploadRequestDto
import io.smileinspector.configservice.dto.ConfigurationResponseDto
import io.smileinspector.configservice.dto.CreateConfigurationRequestDto
import io.smileinspector.configservice.dto.DeleteResponseDto
import io.smileinspector.configservice.dto.EffectiveConfigurationResponse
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
class EffectiveConfigurationControllerTest(
    @param:Client("/") private val client: HttpClient,
    private val s3Client: S3AsyncClient,
    private val testStateCleaner: TestStateCleaner,
    @param:Value("\${aws.s3.bucket-name}") private val bucketName: String,
) : StringSpec() {

    companion object {
        private val postgresContainer = PostgresTestContainer()
        private val s3TestContainer = S3TestContainer()

        private const val VERSION = "1.0.0.0"
        private const val TEST_JSON_BODY = """{"key":"value","num":42}"""

        // Mirrors MockSecurityFactory — ROOT_ADMIN with these uids.
        private val CURRENT_USER_UID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        private val CURRENT_ACCOUNT_UID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000002")

        init {
            postgresContainer.start()
            s3TestContainer.start()
        }
    }

    init {
        beforeEach { testStateCleaner.resetState() }
        afterEach { testStateCleaner.resetState() }

        "GET effective without userUid merges default+account+user for caller" {
            val app = "effApp"
            val cfg = "effCfg"
            createConfigViaUpload(app, cfg, body = """{"theme":"light","base":true}""", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(
                app, cfg, body = """{"theme":"dark"}""",
                type = ConfigurationType.ACCOUNT, accountUid = CURRENT_ACCOUNT_UID,
            )
            createConfigViaUpload(
                app, cfg, body = """{"userOnly":true}""",
                type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )

            val response = getEffective(app, cfg, VERSION)
            response.status shouldBe HttpStatus.OK
            val body = response.body()!!
            body.strategy shouldBe "json-merge"
            body.sources.map { it.type } shouldBe listOf("default", "account", "user")
            body.sources.first { it.type == "user" }.userUid shouldBe CURRENT_USER_UID
        }

        "GET effective with userUid=self matches no-userUid response" {
            val app = "effSelfApp"
            val cfg = "effSelfCfg"
            createConfigViaUpload(app, cfg, type = ConfigurationType.DEFAULT)
            createConfigViaUpload(
                app, cfg, body = """{"userOnly":true}""",
                type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )

            val withoutUid = getEffective(app, cfg, VERSION).body()!!
            val withSelfUid = getEffective(app, cfg, VERSION, userUid = CURRENT_USER_UID).body()!!

            withSelfUid.sources.map { it.uid } shouldBe withoutUid.sources.map { it.uid }
            withSelfUid.checksum shouldBe withoutUid.checksum
        }

        "GET effective?userUid=other targets the requested user's USER scope" {
            val app = "effImpApp"
            val cfg = "effImpCfg"
            val otherUser = UUID.fromString("00000000-0000-0000-0000-0000000000aa")
            createConfigViaUpload(app, cfg, body = """{"src":"default"}""", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(
                app, cfg, body = """{"src":"selfUser"}""",
                type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )
            createConfigViaUpload(
                app, cfg, body = """{"src":"otherUser"}""",
                type = ConfigurationType.USER, userUid = otherUser,
            )

            val response = getEffective(app, cfg, VERSION, userUid = otherUser).body()!!
            val userSource = response.sources.single { it.type == "user" }
            userSource.userUid shouldBe otherUser
        }

        "GET effective falls back to direct strategy when scopes have mixed mime types" {
            val app = "effDirectApp"
            val cfg = "effDirectCfg"
            createConfigViaUpload(
                app, cfg, body = """{"k":"v"}""",
                mimeType = "application/json",
                type = ConfigurationType.DEFAULT,
            )
            createConfigViaUpload(
                app, cfg, body = "binary-blob",
                mimeType = "application/octet-stream",
                type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )

            val body = getEffective(app, cfg, VERSION).body()!!
            body.strategy shouldBe "direct-override"
            // For direct, sources contains exactly the selected source.
            body.sources.single().type shouldBe "user"
        }

        "GET effective resolves the highest version not exceeding maxVersion" {
            val app = "effVerApp"
            val cfg = "effVerCfg"
            createConfigViaUpload(app, cfg, version = "1.0.0.0", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(app, cfg, version = "1.2.0.0", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(app, cfg, version = "2.0.0.0", type = ConfigurationType.DEFAULT)

            getEffective(app, cfg, "1.0.0.0").body()!!.sources.single().version shouldBe "1.0.0.0"
            getEffective(app, cfg, "1.5.0.0").body()!!.sources.single().version shouldBe "1.2.0.0"
            getEffective(app, cfg, "2.5.0.0").body()!!.sources.single().version shouldBe "2.0.0.0"
        }

        "DELETE effective removes configs <= maxVersion across all scopes for caller" {
            val app = "effDelApp"
            val cfg = "effDelCfg"
            createConfigViaUpload(app, cfg, version = "1.0.0.0", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(app, cfg, version = "1.5.0.0", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(app, cfg, version = "2.0.0.0", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(
                app, cfg, version = "1.0.0.0",
                type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )

            val deleteResponse = client.toBlocking().exchange(
                HttpRequest.DELETE<Any>("/v1/configurations/effective/$app/$cfg?maxVersion=1.5.0.0"),
                DeleteResponseDto::class.java,
            )
            deleteResponse.status shouldBe HttpStatus.OK
            deleteResponse.body()!!.deletedCount shouldBe 3

            // Surviving config: DEFAULT 2.0.0.0 — pull it via effective at maxVersion 2.x.
            val survivor = getEffective(app, cfg, "2.5.0.0").body()!!
            survivor.sources.single().version shouldBe "2.0.0.0"
        }
    }

    // --- Helpers ---

    private fun getEffective(
        appName: String,
        configName: String,
        maxVersion: String,
        userUid: UUID? = null,
    ): HttpResponse<EffectiveConfigurationResponse> {
        val params = mutableListOf("maxVersion=$maxVersion")
        userUid?.let { params.add("userUid=$it") }
        return client.toBlocking().exchange(
            HttpRequest.GET<Any>("/v1/configurations/effective/$appName/$configName?${params.joinToString("&")}"),
            EffectiveConfigurationResponse::class.java,
        )
    }

    private fun createConfigViaUpload(
        appName: String,
        configName: String,
        version: String = VERSION,
        body: String = TEST_JSON_BODY,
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
