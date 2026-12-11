package io.smileinspector.configservice.controller

import com.fasterxml.jackson.databind.ObjectMapper
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotBeBlank
import io.kotest.matchers.string.shouldNotContain
import io.micronaut.context.annotation.Value
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.configservice.dto.CompleteUploadRequestDto
import io.smileinspector.configservice.dto.ConfigurationListResponseDto
import io.smileinspector.configservice.dto.ConfigurationResponseDto
import io.smileinspector.configservice.dto.CopyConfigurationRequestDto
import io.smileinspector.configservice.dto.CreateConfigurationRequestDto
import io.smileinspector.configservice.dto.InitiateUpdateUploadRequestDto
import io.smileinspector.configservice.dto.InitiateUploadResponseDto
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.postgres.PostgresTestContainer
import io.smileinspector.configservice.s3.S3TestContainer
import io.smileinspector.configservice.service.upload.UploadToken
import io.smileinspector.configservice.service.upload.UploadTokenService
import io.smileinspector.configservice.util.sha256Hex
import software.amazon.awssdk.core.async.AsyncRequestBody
import software.amazon.awssdk.core.async.AsyncResponseTransformer
import software.amazon.awssdk.services.s3.S3AsyncClient
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

@MicronautTest(transactional = false, environments = [Environment.TEST])
class ConfigurationsControllerTest(
    @param:Client("/") private val client: HttpClient,
    private val s3Client: S3AsyncClient,
    private val testStateCleaner: TestStateCleaner,
    private val uploadTokenService: UploadTokenService,
    @param:Value("\${aws.s3.bucket-name}") private val bucketName: String,
) : StringSpec() {

    companion object {
        private val postgresContainer = PostgresTestContainer()
        private val s3TestContainer = S3TestContainer()

        private const val APP_NAME = "exactTestApp"
        private const val CONFIG_NAME = "exactConfig"
        private const val VERSION = "1.0.0.0"
        private const val TEST_JSON_BODY = """{"key":"value","num":42}"""
        private const val UPDATED_JSON_BODY = """{"key":"updated","num":99}"""

        init {
            postgresContainer.start()
            s3TestContainer.start()
        }
    }

    init {
        beforeEach { testStateCleaner.resetState() }
        afterEach { testStateCleaner.resetState() }

        // --- POST /uploads/presigned-urls (initiate create) ---

        "uploads/presigned-urls returns uploadToken and presignedUrl" {
            val response = initiateCreate()

            response.status shouldBe HttpStatus.OK
            val body = response.body()!!
            body.uploadToken.shouldNotBeBlank()
            body.presignedUrl.shouldNotBeBlank()
            body.expiresAt.isAfter(Instant.now()).shouldBeTrue()
        }

        "uploads/complete response body carries exactly the configuration fields" {
            val initResponse = initiateCreate().body()!!
            putToS3(decodeS3Key(initResponse.uploadToken), TEST_JSON_BODY.toByteArray(), "application/json")
            val raw = client.toBlocking().exchange(
                HttpRequest.POST("/v1/configurations/uploads/complete", CompleteUploadRequestDto(initResponse.uploadToken)),
                String::class.java
            ).body()!!

            ObjectMapper().readTree(raw).fieldNames().asSequence().toSet() shouldBe setOf(
                "type", "uid", "accountUid", "userUid", "appName", "configName", "version",
                "downloadUrl", "mimeType", "checksum", "createdByUid", "modifiedByUid",
                "configurationSetUid",
            )
        }

        "full create flow via uploads/presigned-urls and uploads/complete" {
            val created = createConfigViaUpload()

            created.appName shouldBe APP_NAME
            created.configName shouldBe CONFIG_NAME
            created.version shouldBe VERSION
            created.type shouldBe ConfigurationType.DEFAULT.value
        }

        "uploads/presigned-urls returns 409 when configuration already exists" {
            createConfigViaUpload()

            val ex = shouldThrow<HttpClientResponseException> {
                initiateCreate()
            }
            ex.status shouldBe HttpStatus.CONFLICT
        }

        "complete full presigned upload flow for user configuration" {
            val userUid = UUID.fromString("00000000-0000-0000-0000-000000000001")
            val created = createConfigViaUpload(
                type = ConfigurationType.USER,
                userUid = userUid,
            )

            created.type shouldBe ConfigurationType.USER.value
            created.userUid shouldBe userUid
        }

        "complete returns 422 when file was not uploaded to S3" {
            val uploadToken = initiateCreate().body()!!.uploadToken

            val ex = shouldThrow<HttpClientResponseException> { completeCreate(uploadToken) }
            ex.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY
        }

        "complete returns 422 when uploaded JSON content is invalid" {
            val uploadToken = initiateCreate().body()!!.uploadToken
            putToS3(decodeS3Key(uploadToken), "not valid json".toByteArray(), "application/json")

            val ex = shouldThrow<HttpClientResponseException> { completeCreate(uploadToken) }
            ex.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY
        }

        "complete accepts non-JSON content without validation" {
            val uploadToken = initiateCreate(mimeType = "application/octet-stream").body()!!.uploadToken
            putToS3(decodeS3Key(uploadToken), "binary content".toByteArray(), "application/octet-stream")

            val response = completeCreate(uploadToken)
            response.status shouldBe HttpStatus.CREATED
        }

        "complete returns 400 for expired uploadToken" {
            val expiredToken = UploadToken(
                s3key = "configurations/$APP_NAME/$VERSION/default/$CONFIG_NAME",
                appName = APP_NAME,
                configName = CONFIG_NAME,
                version = VERSION,
                mimeType = "application/json",
                type = "DEFAULT",
                accountUid = null,
                userUid = null,
                expiresAtEpochMilli = Instant.now().minusSeconds(1).toEpochMilli(),
            )
            val uploadToken = uploadTokenService.sign(expiredToken)

            val ex = shouldThrow<HttpClientResponseException> { completeCreate(uploadToken) }
            ex.status shouldBe HttpStatus.BAD_REQUEST
        }

        "complete returns 400 for tampered uploadToken signature" {
            val uploadToken = initiateCreate().body()!!.uploadToken
            val (payload, sig) = uploadToken.split(".")
            val tampered = payload + "." + sig.dropLast(1) + if (sig.last() == 'A') 'B' else 'A'

            val ex = shouldThrow<HttpClientResponseException> { completeCreate(tampered) }
            ex.status shouldBe HttpStatus.BAD_REQUEST
        }

        "complete returns 400 for malformed uploadToken" {
            val ex = shouldThrow<HttpClientResponseException> { completeCreate("not-a-valid-token") }
            ex.status shouldBe HttpStatus.BAD_REQUEST
        }

        // --- GET /{uid} ---

        "GET by uid returns configuration with downloadUrl" {
            val created = createConfigViaUpload()

            val response = getByUid(created.uid)

            response.status shouldBe HttpStatus.OK
            val body = response.body()!!
            body.uid shouldBe created.uid
            body.appName shouldBe APP_NAME
            body.configName shouldBe CONFIG_NAME
            body.version shouldBe VERSION
            body.mimeType shouldBe "application/json"
            body.downloadUrl.shouldNotBeBlank()
            body.checksum shouldBe TEST_JSON_BODY.toByteArray(StandardCharsets.UTF_8).sha256Hex()
        }

        "GET by uid returns 404 for nonexistent uid" {
            val ex = shouldThrow<HttpClientResponseException> {
                getByUid(UUID.randomUUID())
            }
            ex.status shouldBe HttpStatus.NOT_FOUND
        }

        // --- DELETE /{uid} ---

        "DELETE by uid removes configuration" {
            val created = createConfigViaUpload()

            val deleteResponse = client.toBlocking().exchange(
                HttpRequest.DELETE<Any>("/v1/configurations/${created.uid}"),
                Void::class.java
            )
            deleteResponse.status shouldBe HttpStatus.NO_CONTENT

            val ex = shouldThrow<HttpClientResponseException> {
                getByUid(created.uid)
            }
            ex.status shouldBe HttpStatus.NOT_FOUND
        }

        "DELETE by uid returns 404 for nonexistent uid" {
            val ex = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.DELETE<Any>("/v1/configurations/${UUID.randomUUID()}"),
                    Void::class.java
                )
            }
            ex.status shouldBe HttpStatus.NOT_FOUND
        }

        // --- Update flow (initiate + complete) ---

        "full update flow replaces content and checksum" {
            val created = createConfigViaUpload()
            val originalChecksum = getByUid(created.uid).body()!!.checksum

            val updateResponse = performUpdate(created.uid, UPDATED_JSON_BODY)

            updateResponse.uid shouldBe created.uid
            updateResponse.appName shouldBe APP_NAME
            updateResponse.mimeType shouldBe "application/json"
            updateResponse.checksum shouldNotBe originalChecksum
            updateResponse.checksum shouldBe UPDATED_JSON_BODY.toByteArray(StandardCharsets.UTF_8).sha256Hex()
        }

        "repeated updates keep the object on its canonical key" {
            val created = createConfigViaUpload()
            val canonicalKey = "configurations/$APP_NAME/$VERSION/default/$CONFIG_NAME"

            repeat(3) { performUpdate(created.uid) }

            val stagedKey = decodeS3Key(initiateUpdate(created.uid).body()!!.uploadToken)
            stagedKey shouldContain canonicalKey
            stagedKey.split("__upload_").size shouldBe 2

            val downloadPath = getByUid(created.uid).body()!!.downloadUrl.substringBefore("?")
            downloadPath shouldContain canonicalKey
            downloadPath shouldNotContain "__upload_"
        }

        "update initiate returns 404 for nonexistent uid" {
            val ex = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST(
                        "/v1/configurations/${UUID.randomUUID()}/uploads/presigned-urls",
                        InitiateUpdateUploadRequestDto(mimeType = "application/json")
                    ),
                    InitiateUploadResponseDto::class.java
                )
            }
            ex.status shouldBe HttpStatus.NOT_FOUND
        }

        "update complete returns 422 when file was not uploaded to S3" {
            val created = createConfigViaUpload()

            val initResponse = initiateUpdate(created.uid).body()!!
            val ex = shouldThrow<HttpClientResponseException> {
                completeUpdate(created.uid, initResponse.uploadToken)
            }
            ex.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY
        }

        "update complete returns 422 for invalid JSON and preserves original content" {
            val created = createConfigViaUpload()
            val originalChecksum = getByUid(created.uid).body()!!.checksum

            val initResponse = initiateUpdate(created.uid).body()!!
            val tempS3Key = decodeS3Key(initResponse.uploadToken)
            putToS3(tempS3Key, "not valid json".toByteArray(), "application/json")

            val ex = shouldThrow<HttpClientResponseException> {
                completeUpdate(created.uid, initResponse.uploadToken)
            }
            ex.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY

            // Original config should be unchanged
            val afterFail = getByUid(created.uid).body()!!
            afterFail.checksum shouldBe originalChecksum
        }

        "update accepts non-JSON content without validation" {
            val created = createConfigViaUpload(mimeType = "application/octet-stream", body = "binary content")

            val updateResponse = performUpdate(
                uid = created.uid,
                body = "updated binary content",
                mimeType = "application/octet-stream"
            )
            updateResponse.mimeType shouldBe "application/octet-stream"
        }

        "update changes mimeType" {
            val created = createConfigViaUpload(mimeType = "application/octet-stream", body = "binary content")

            val updateResponse = performUpdate(
                uid = created.uid,
                body = TEST_JSON_BODY,
                mimeType = "application/json"
            )
            updateResponse.mimeType shouldBe "application/json"
        }

        "update complete returns 400 for expired token" {
            val created = createConfigViaUpload()

            val expiredToken = UploadToken(
                s3key = "configurations/$APP_NAME/$VERSION/default/$CONFIG_NAME/__upload_${UUID.randomUUID()}",
                appName = APP_NAME,
                configName = CONFIG_NAME,
                version = VERSION,
                mimeType = "application/json",
                type = "DEFAULT",
                accountUid = null,
                userUid = null,
                expiresAtEpochMilli = Instant.now().minusSeconds(1).toEpochMilli(),
                existingConfigUid = created.uid.toString(),
            )
            val signedToken = uploadTokenService.sign(expiredToken)

            val ex = shouldThrow<HttpClientResponseException> {
                completeUpdate(created.uid, signedToken)
            }
            ex.status shouldBe HttpStatus.BAD_REQUEST
        }

        // --- GET /v1/configurations (list) ---

        "GET /v1/configurations returns all configs for root admin" {
            createConfigViaUpload(appName = "app1", configName = "cfg1")
            createConfigViaUpload(appName = "app2", configName = "cfg2")

            val response = listConfigurations()
            response.status shouldBe HttpStatus.OK
            val body = response.body()!!
            body.totalCount shouldBe 2
            body.items.size shouldBe 2
        }

        "GET /v1/configurations?type=default filters by type" {
            createConfigViaUpload(appName = "app1", configName = "cfg1", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(
                appName = "app2", configName = "cfg2",
                type = ConfigurationType.USER,
                userUid = UUID.fromString("00000000-0000-0000-0000-000000000001"),
            )

            val response = listConfigurations(type = "DEFAULT")
            val body = response.body()!!
            body.totalCount shouldBe 1
            body.items[0].type shouldBe "default"
        }

        "GET /v1/configurations?searchTerm searches across fields" {
            createConfigViaUpload(appName = "mySpecialApp", configName = "cfg1")
            createConfigViaUpload(appName = "otherApp", configName = "cfg2")

            val response = listConfigurations(searchTerm = "mySpecial")
            val body = response.body()!!
            body.totalCount shouldBe 1
            body.items[0].appName shouldBe "mySpecialApp"
        }

        "GET /v1/configurations?searchTerm searches by mimeType" {
            createConfigViaUpload(appName = "app1", configName = "cfg1", mimeType = "application/json")
            createConfigViaUpload(appName = "app2", configName = "cfg2", mimeType = "application/octet-stream", body = "binary")

            val response = listConfigurations(searchTerm = "octet-stream")
            val body = response.body()!!
            body.totalCount shouldBe 1
            body.items[0].appName shouldBe "app2"
        }

        "GET /v1/configurations?accountUid filters by account (root admin)" {
            val targetAccount = UUID.fromString("00000000-0000-0000-0000-000000000002")
            val otherAccount = UUID.fromString("00000000-0000-0000-0000-0000000000aa")
            createConfigViaUpload(appName = "app1", configName = "cfg1", type = ConfigurationType.ACCOUNT, accountUid = targetAccount)
            createConfigViaUpload(appName = "app2", configName = "cfg2", type = ConfigurationType.ACCOUNT, accountUid = otherAccount)
            createConfigViaUpload(appName = "app3", configName = "cfg3", type = ConfigurationType.DEFAULT)

            val response = listConfigurations(accountUid = targetAccount)
            val body = response.body()!!
            body.totalCount shouldBe 1
            body.items[0].appName shouldBe "app1"
        }

        "GET /v1/configurations?userUid filters by user (root admin)" {
            val userA = UUID.fromString("00000000-0000-0000-0000-000000000001")
            val userB = UUID.fromString("00000000-0000-0000-0000-0000000000bb")
            createConfigViaUpload(appName = "app1", configName = "cfg1", type = ConfigurationType.USER, userUid = userA)
            createConfigViaUpload(appName = "app2", configName = "cfg2", type = ConfigurationType.USER, userUid = userB)

            val response = listConfigurations(userUid = userA)
            val body = response.body()!!
            body.totalCount shouldBe 1
            body.items[0].appName shouldBe "app1"
        }

        "GET /v1/configurations?versionMin filters by lower bound" {
            createConfigViaUpload(appName = "app1", configName = "cfg1", version = "1.0.0.0")
            createConfigViaUpload(appName = "app2", configName = "cfg2", version = "2.0.0.0")
            createConfigViaUpload(appName = "app3", configName = "cfg3", version = "3.0.0.0")

            val response = listConfigurations(versionMin = "2")
            val body = response.body()!!
            body.totalCount shouldBe 2
            body.items.map { it.version }.toSet() shouldBe setOf("2.0.0.0", "3.0.0.0")
        }

        "GET /v1/configurations?versionMax filters by upper bound" {
            createConfigViaUpload(appName = "app1", configName = "cfg1", version = "1.0.0.0")
            createConfigViaUpload(appName = "app2", configName = "cfg2", version = "2.0.0.0")
            createConfigViaUpload(appName = "app3", configName = "cfg3", version = "3.0.0.0")

            val response = listConfigurations(versionMax = "2")
            val body = response.body()!!
            body.totalCount shouldBe 2
            body.items.map { it.version }.toSet() shouldBe setOf("1.0.0.0", "2.0.0.0")
        }

        "GET /v1/configurations?versionMin&versionMax range filter" {
            createConfigViaUpload(appName = "app1", configName = "cfg1", version = "1.0.0.0")
            createConfigViaUpload(appName = "app2", configName = "cfg2", version = "1.5.0.0")
            createConfigViaUpload(appName = "app3", configName = "cfg3", version = "2.0.0.0")
            createConfigViaUpload(appName = "app4", configName = "cfg4", version = "3.0.0.0")

            val response = listConfigurations(versionMin = "1.5", versionMax = "2")
            val body = response.body()!!
            body.totalCount shouldBe 2
            body.items.map { it.version }.toSet() shouldBe setOf("1.5.0.0", "2.0.0.0")
        }

        "GET /v1/configurations?sort=version,desc sorts by version descending" {
            createConfigViaUpload(appName = "app1", configName = "cfg1", version = "1.0.0.0")
            createConfigViaUpload(appName = "app2", configName = "cfg2", version = "2.5.1.0")
            createConfigViaUpload(appName = "app3", configName = "cfg3", version = "1.5.0.0")

            val response = listConfigurations(sort = "version,desc")
            val body = response.body()!!
            body.items.map { it.version } shouldBe listOf("2.5.1.0", "1.5.0.0", "1.0.0.0")
        }

        "GET /v1/configurations?sort=version,asc sorts by version ascending" {
            createConfigViaUpload(appName = "app1", configName = "cfg1", version = "2.5.1.0")
            createConfigViaUpload(appName = "app2", configName = "cfg2", version = "1.0.0.0")
            createConfigViaUpload(appName = "app3", configName = "cfg3", version = "1.5.0.0")

            val response = listConfigurations(sort = "version,asc")
            val body = response.body()!!
            body.items.map { it.version } shouldBe listOf("1.0.0.0", "1.5.0.0", "2.5.1.0")
        }

        "GET /v1/configurations?sort=appName,asc passes non-version sort through unchanged" {
            createConfigViaUpload(appName = "zeta", configName = "cfg1")
            createConfigViaUpload(appName = "alpha", configName = "cfg2")
            createConfigViaUpload(appName = "mike", configName = "cfg3")

            val response = listConfigurations(sort = "appName,asc")
            val body = response.body()!!
            body.items.map { it.appName } shouldBe listOf("alpha", "mike", "zeta")
        }

        "GET /v1/configurations pagination works" {
            repeat(3) { i ->
                createConfigViaUpload(appName = "app$i", configName = "cfg$i")
            }

            val response = listConfigurations(page = 0, size = 2)
            val body = response.body()!!
            body.totalCount shouldBe 3
            body.items.size shouldBe 2
            body.totalPages shouldBe 2
            body.hasNext shouldBe true
            body.hasPrev shouldBe false
        }

        // --- POST /{uid}/copy ---

        "copies a configuration into another version with its content" {
            val source = createConfigViaUpload()

            val copied = copyConfig(source.uid, CopyConfigurationRequestDto(version = "2.0.0.0")).body()!!

            copied.uid shouldNotBe source.uid
            copied.version shouldBe "2.0.0.0"
            copied.configName shouldBe CONFIG_NAME
            copied.checksum shouldBe source.checksum
            readFromS3("configurations/$APP_NAME/2.0.0.0/default/$CONFIG_NAME") shouldBe TEST_JSON_BODY
        }

        "copies a configuration under another app name" {
            val source = createConfigViaUpload()

            val copied = copyConfig(
                source.uid,
                CopyConfigurationRequestDto(version = "2.0.0.0", appName = "otherApp"),
            ).body()!!

            copied.appName shouldBe "otherApp"
            readFromS3("configurations/otherApp/2.0.0.0/default/$CONFIG_NAME") shouldBe TEST_JSON_BODY
        }

        "copies a user configuration into the account its owner belongs to" {
            val userUid = UUID.fromString("00000000-0000-0000-0000-000000000001")
            val source = createConfigViaUpload(type = ConfigurationType.USER, userUid = userUid)

            val copied = copyConfig(
                source.uid,
                CopyConfigurationRequestDto(type = ConfigurationType.ACCOUNT),
            ).body()!!

            copied.type shouldBe ConfigurationType.ACCOUNT.value
            copied.accountUid shouldBe source.accountUid
            copied.userUid shouldBe null
            copied.version shouldBe VERSION
            readFromS3(
                "configurations/$APP_NAME/$VERSION/account/${source.accountUid}/$CONFIG_NAME"
            ) shouldBe TEST_JSON_BODY
        }

        "copies a user configuration into a named account rather than its owner's" {
            val userUid = UUID.fromString("00000000-0000-0000-0000-000000000001")
            val otherAccountUid = UUID.fromString("00000000-0000-0000-0000-0000000000a9")
            val source = createConfigViaUpload(type = ConfigurationType.USER, userUid = userUid)

            val copied = copyConfig(
                source.uid,
                CopyConfigurationRequestDto(type = ConfigurationType.ACCOUNT, accountUid = otherAccountUid),
            ).body()!!

            copied.accountUid shouldBe otherAccountUid
            source.accountUid shouldNotBe otherAccountUid
        }

        "copying onto an existing configuration is refused and leaves its content alone" {
            val source = createConfigViaUpload()
            createConfigViaUpload(version = "2.0.0.0", body = UPDATED_JSON_BODY)

            val ex = shouldThrow<HttpClientResponseException> {
                copyConfig(source.uid, CopyConfigurationRequestDto(version = "2.0.0.0"))
            }

            ex.status shouldBe HttpStatus.CONFLICT
            readFromS3("configurations/$APP_NAME/2.0.0.0/default/$CONFIG_NAME") shouldBe UPDATED_JSON_BODY
        }
    }

    // --- Helpers ---

    private fun listConfigurations(
        type: String? = null,
        accountUid: UUID? = null,
        userUid: UUID? = null,
        versionMin: String? = null,
        versionMax: String? = null,
        searchTerm: String? = null,
        page: Int? = null,
        size: Int? = null,
        sort: String? = null,
    ): HttpResponse<ConfigurationListResponseDto> {
        val params = mutableListOf<String>()
        type?.let { params.add("type=$it") }
        accountUid?.let { params.add("accountUid=$it") }
        userUid?.let { params.add("userUid=$it") }
        versionMin?.let { params.add("versionMin=$it") }
        versionMax?.let { params.add("versionMax=$it") }
        searchTerm?.let { params.add("searchTerm=$it") }
        page?.let { params.add("page=$it") }
        size?.let { params.add("size=$it") }
        sort?.let { params.add("sort=$it") }
        val query = if (params.isNotEmpty()) "?${params.joinToString("&")}" else ""
        return client.toBlocking().exchange(
            HttpRequest.GET<Any>("/v1/configurations$query"),
            ConfigurationListResponseDto::class.java
        )
    }

    private fun completeCreate(uploadToken: String) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/configurations/uploads/complete", CompleteUploadRequestDto(uploadToken)),
        ConfigurationResponseDto::class.java
    )

    private fun initiateCreate(
        appName: String = APP_NAME,
        configName: String = CONFIG_NAME,
        version: String = VERSION,
        mimeType: String = "application/json",
        type: ConfigurationType = ConfigurationType.DEFAULT,
        accountUid: UUID? = null,
        userUid: UUID? = null,
    ) = client.toBlocking().exchange(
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
    )

    private fun createConfigViaUpload(
        appName: String = APP_NAME,
        configName: String = CONFIG_NAME,
        version: String = VERSION,
        body: String = TEST_JSON_BODY,
        mimeType: String = "application/json",
        type: ConfigurationType = ConfigurationType.DEFAULT,
        accountUid: UUID? = null,
        userUid: UUID? = null,
    ): ConfigurationResponseDto {
        val initResponse = initiateCreate(appName, configName, version, mimeType, type, accountUid, userUid).body()!!
        val s3key = decodeS3Key(initResponse.uploadToken)
        putToS3(s3key, body.toByteArray(), mimeType)
        return client.toBlocking().exchange(
            HttpRequest.POST("/v1/configurations/uploads/complete", CompleteUploadRequestDto(initResponse.uploadToken)),
            ConfigurationResponseDto::class.java
        ).body()!!
    }

    private fun getByUid(uid: UUID) = client.toBlocking().exchange(
        HttpRequest.GET<Any>("/v1/configurations/$uid"),
        ConfigurationResponseDto::class.java
    )

    private fun initiateUpdate(uid: UUID, mimeType: String = "application/json") =
        client.toBlocking().exchange(
            HttpRequest.POST(
                "/v1/configurations/$uid/uploads/presigned-urls",
                InitiateUpdateUploadRequestDto(mimeType = mimeType)
            ),
            InitiateUploadResponseDto::class.java
        )

    private fun completeUpdate(uid: UUID, uploadToken: String) =
        client.toBlocking().exchange(
            HttpRequest.POST(
                "/v1/configurations/$uid/uploads/complete",
                CompleteUploadRequestDto(uploadToken)
            ),
            ConfigurationResponseDto::class.java
        )

    private fun performUpdate(
        uid: UUID,
        body: String = UPDATED_JSON_BODY,
        mimeType: String = "application/json",
    ): ConfigurationResponseDto {
        val initResponse = initiateUpdate(uid, mimeType).body()!!
        val tempS3Key = decodeS3Key(initResponse.uploadToken)
        putToS3(tempS3Key, body.toByteArray(), mimeType)
        return completeUpdate(uid, initResponse.uploadToken).body()!!
    }

    private fun copyConfig(uid: UUID, request: CopyConfigurationRequestDto) =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/configurations/$uid/copy", request),
            ConfigurationResponseDto::class.java
        )

    private fun readFromS3(s3key: String): String =
        s3Client.getObject({ it.bucket(bucketName).key(s3key) }, AsyncResponseTransformer.toBytes())
            .get(10, TimeUnit.SECONDS)
            .asString(StandardCharsets.UTF_8)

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
