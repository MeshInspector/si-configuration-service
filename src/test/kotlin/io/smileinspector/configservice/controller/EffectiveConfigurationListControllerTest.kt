package io.smileinspector.configservice.controller

import com.fasterxml.jackson.databind.ObjectMapper
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.context.annotation.Value
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.configservice.dto.CompleteUploadRequestDto
import io.smileinspector.configservice.dto.ConfigurationResponseDto
import io.smileinspector.configservice.dto.CreateConfigurationRequestDto
import io.smileinspector.configservice.dto.DeleteResponseDto
import io.smileinspector.configservice.dto.EffectiveConfigurationListResponseDto
import io.smileinspector.configservice.dto.EffectiveConfigurationResponse
import io.smileinspector.configservice.dto.InitiateUploadResponseDto
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.postgres.PostgresTestContainer
import io.smileinspector.configservice.s3.S3TestContainer
import io.smileinspector.configservice.service.BackgroundTaskManager
import software.amazon.awssdk.core.async.AsyncRequestBody
import software.amazon.awssdk.services.s3.S3AsyncClient
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

@MicronautTest(transactional = false, environments = [Environment.TEST])
class EffectiveConfigurationListControllerTest(
    @param:Client("/") private val client: HttpClient,
    private val s3Client: S3AsyncClient,
    private val testStateCleaner: TestStateCleaner,
    private val backgroundTaskManager: BackgroundTaskManager,
    @param:Value("\${aws.s3.bucket-name}") private val bucketName: String,
) : StringSpec() {

    companion object {
        private val postgresContainer = PostgresTestContainer()
        private val s3TestContainer = S3TestContainer()

        private const val VERSION = "1.0.0.0"
        private const val TEST_JSON_BODY = """{"key":"value","num":42}"""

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

        "json-merge GET indexes a row with target context" {
            val app = "idxMergeApp"
            val cfg = "idxMergeCfg"
            val defaultResp = createConfigViaUpload(app, cfg, body = """{"theme":"light"}""", version = "1.2.0.0", type = ConfigurationType.DEFAULT)
            val userResp = createConfigViaUpload(
                app, cfg, body = """{"userOnly":true}""", version = "1.4.0.0",
                type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )

            val effective = getEffective(app, cfg, "1.9.0.0").body()!!
            effective.strategy shouldBe "json-merge"

            val list = listEffective(appName = app).body()!!
            list.totalCount shouldBe 1
            val item = list.items.single()
            item.strategy shouldBe "json-merge"
            item.appName shouldBe app
            item.configName shouldBe cfg
            // Resolved version = winning source's version (USER's 1.4.0.0).
            item.version shouldBe "1.4.0.0"
            item.sources shouldHaveSize 2
            item.sources.map { it.uid } shouldBe listOf(defaultResp.uid, userResp.uid)
            item.sources.map { it.type } shouldBe listOf("default", "user")
            item.sources.map { it.version } shouldBe listOf("1.2.0.0", "1.4.0.0")
        }

        "direct-override GET indexes a row with the selected source" {
            val app = "idxDirectApp"
            val cfg = "idxDirectCfg"
            createConfigViaUpload(
                app, cfg, body = """{"k":"v"}""", version = "1.0.0.0", mimeType = "application/json",
                type = ConfigurationType.DEFAULT,
            )
            val userResp = createConfigViaUpload(
                app, cfg, body = "binary-blob", version = "2.3.0.0", mimeType = "application/octet-stream",
                type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )

            val effective = getEffective(app, cfg, "9.9.9.9").body()!!
            effective.strategy shouldBe "direct-override"

            val list = listEffective(appName = app).body()!!
            list.totalCount shouldBe 1
            val item = list.items.single()
            item.strategy shouldBe "direct-override"
            // USER source is highest priority (last in scope-ordered sources list).
            item.sources.last().uid shouldBe userResp.uid
            item.version shouldBe "2.3.0.0"
            item.sources.map { it.uid } shouldContain userResp.uid
            item.sources.map { it.type } shouldContain "user"
        }

        "filter by sourceUid matches effective rows linked to that Configuration in any scope" {
            // App A uses a shared DEFAULT source; App B uses its own.
            val sharedDefault = createConfigViaUpload("appSrcFilterA", "c", type = ConfigurationType.DEFAULT)
            createConfigViaUpload("appSrcFilterA", "c", body = """{"u":1}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID)
            getEffective("appSrcFilterA", "c", VERSION)

            val unrelatedDefault = createConfigViaUpload("appSrcFilterB", "c", type = ConfigurationType.DEFAULT)
            createConfigViaUpload("appSrcFilterB", "c", body = """{"u":2}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID)
            getEffective("appSrcFilterB", "c", VERSION)

            val bySharedDefault = listEffective(extraParams = listOf("sourceUid=${sharedDefault.uid}")).body()!!
            bySharedDefault.items.map { it.appName } shouldBe listOf("appSrcFilterA")

            val byUnrelatedDefault = listEffective(extraParams = listOf("sourceUid=${unrelatedDefault.uid}")).body()!!
            byUnrelatedDefault.items.map { it.appName } shouldBe listOf("appSrcFilterB")
        }

        "repeated GET keeps a single row (idempotency)" {
            val app = "idxIdemApp"
            val cfg = "idxIdemCfg"
            createConfigViaUpload(app, cfg, type = ConfigurationType.DEFAULT)
            createConfigViaUpload(
                app, cfg, body = """{"u":1}""",
                type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )

            getEffective(app, cfg, VERSION).status shouldBe HttpStatus.OK
            getEffective(app, cfg, VERSION).status shouldBe HttpStatus.OK
            getEffective(app, cfg, VERSION).status shouldBe HttpStatus.OK

            val list = listEffective(appName = app).body()!!
            list.totalCount shouldBe 1
        }

        "filter by strategy splits json-merge from direct-override" {
            val mergeApp = "stratMergeApp"
            val directApp = "stratDirectApp"

            createConfigViaUpload(mergeApp, "c", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(mergeApp, "c", body = """{"u":1}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID)
            getEffective(mergeApp, "c", VERSION)

            createConfigViaUpload(directApp, "c", mimeType = "application/json", type = ConfigurationType.DEFAULT)
            createConfigViaUpload(directApp, "c", body = "blob", mimeType = "application/octet-stream", type = ConfigurationType.USER, userUid = CURRENT_USER_UID)
            getEffective(directApp, "c", VERSION)

            val mergeList = listEffective(strategy = "json-merge").body()!!
            mergeList.items.map { it.appName } shouldContain mergeApp
            mergeList.items.map { it.appName }.shouldNotContain(directApp)

            val directList = listEffective(strategy = "direct-override").body()!!
            directList.items.map { it.appName } shouldContain directApp
            directList.items.map { it.appName }.shouldNotContain(mergeApp)
        }

        "search term matches by appName or configName (ILIKE)" {
            createConfigViaUpload("payments-api", "feature-flags", type = ConfigurationType.DEFAULT)
            createConfigViaUpload("payments-api", "feature-flags", body = """{"u":1}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID)
            getEffective("payments-api", "feature-flags", VERSION)

            createConfigViaUpload("billing-svc", "rate-card", type = ConfigurationType.DEFAULT)
            createConfigViaUpload("billing-svc", "rate-card", body = """{"u":2}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID)
            getEffective("billing-svc", "rate-card", VERSION)

            val payments = listEffective(searchTerm = "pay").body()!!
            payments.items shouldHaveSize 1
            payments.items.single().appName shouldBe "payments-api"

            val flags = listEffective(searchTerm = "flag").body()!!
            flags.items shouldHaveSize 1
            flags.items.single().configName shouldBe "feature-flags"
        }

        "sort by resolvedVersion expands across 4 version columns" {
            // Three effective resolutions where the winning source carries different versions.
            createConfigViaUpload("sortApp1", "c", version = "3.0.0.0", type = ConfigurationType.DEFAULT)
            createConfigViaUpload("sortApp2", "c", version = "1.5.0.0", type = ConfigurationType.DEFAULT)
            createConfigViaUpload("sortApp3", "c", version = "2.0.0.0", type = ConfigurationType.DEFAULT)
            getEffective("sortApp1", "c", "9.9.9.9")
            getEffective("sortApp2", "c", "9.9.9.9")
            getEffective("sortApp3", "c", "9.9.9.9")

            val ascending = listEffective(extraParams = listOf("sort=resolvedVersion,asc")).body()!!
            ascending.items.map { it.version } shouldBe listOf("1.5.0.0", "2.0.0.0", "3.0.0.0")

            val descending = listEffective(extraParams = listOf("sort=resolvedVersion,desc")).body()!!
            descending.items.map { it.version } shouldBe listOf("3.0.0.0", "2.0.0.0", "1.5.0.0")
        }

        "pagination respects page and size" {
            // Seed 3 distinct effective resolutions.
            repeat(3) { i ->
                val app = "pageApp$i"
                createConfigViaUpload(app, "c", type = ConfigurationType.DEFAULT)
                createConfigViaUpload(app, "c", body = """{"u":$i}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID)
                getEffective(app, "c", VERSION)
            }

            val firstPage = listEffective(extraParams = listOf("page=0", "size=2")).body()!!
            firstPage.totalCount shouldBe 3
            firstPage.totalPages shouldBe 2
            firstPage.items shouldHaveSize 2
            firstPage.hasNext shouldBe true
            firstPage.hasPrev shouldBe false

            val secondPage = listEffective(extraParams = listOf("page=1", "size=2")).body()!!
            secondPage.items shouldHaveSize 1
            secondPage.hasNext shouldBe false
            secondPage.hasPrev shouldBe true
        }

        "DELETE effective removes indexed rows whose sources were deleted" {
            val app = "cleanupApp"
            val cfg = "cleanupCfg"
            createConfigViaUpload(app, cfg, type = ConfigurationType.DEFAULT)
            createConfigViaUpload(app, cfg, body = """{"u":1}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID)
            getEffective(app, cfg, VERSION)

            listEffective(appName = app).body()!!.totalCount shouldBe 1

            val deleteResponse = client.toBlocking().exchange(
                HttpRequest.DELETE<Any>("/v1/configurations/effective/$app/$cfg?maxVersion=$VERSION"),
                DeleteResponseDto::class.java,
            )
            deleteResponse.status shouldBe HttpStatus.OK

            listEffective(appName = app).body()!!.totalCount shouldBe 0
        }

        "DELETE effective preserves indexed rows whose sources are above maxVersion" {
            val app = "cleanupKeepApp"
            val cfg = "cleanupKeepCfg"
            createConfigViaUpload(app, cfg, version = "1.0.0.0", type = ConfigurationType.DEFAULT)
            val survivor = createConfigViaUpload(app, cfg, version = "2.0.0.0", type = ConfigurationType.DEFAULT)
            // Resolve effective at 2.x — references only the 2.0.0.0 source.
            getEffective(app, cfg, "2.5.0.0")

            listEffective(appName = app).body()!!.totalCount shouldBe 1

            val deleteResponse = client.toBlocking().exchange(
                HttpRequest.DELETE<Any>("/v1/configurations/effective/$app/$cfg?maxVersion=1.5.0.0"),
                DeleteResponseDto::class.java,
            )
            deleteResponse.status shouldBe HttpStatus.OK

            val remaining = listEffective(appName = app).body()!!
            remaining.totalCount shouldBe 1
            remaining.items.single().sources.single().uid shouldBe survivor.uid
        }

        "GET effective by uid returns the indexed row with sources and downloadUrl" {
            val app = "byUidApp"
            val cfg = "byUidCfg"
            val defaultResp = createConfigViaUpload(app, cfg, type = ConfigurationType.DEFAULT)
            val userResp = createConfigViaUpload(
                app, cfg, body = """{"u":1}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )
            getEffective(app, cfg, VERSION)

            val uid = listEffective(appName = app).body()!!.items.single().uid

            val response = client.toBlocking().exchange(
                HttpRequest.GET<Any>("/v1/configurations/effective/by-uid/$uid"),
                EffectiveConfigurationResponse::class.java,
            )
            response.status shouldBe HttpStatus.OK
            val body = response.body()!!
            body.uid shouldBe uid
            body.appName shouldBe app
            body.configName shouldBe cfg
            body.sources.map { it.uid } shouldBe listOf(defaultResp.uid, userResp.uid)
            body.downloadUrl shouldNotBe ""
        }

        "GET effective by unknown uid returns 404" {
            val ex = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.GET<Any>("/v1/configurations/effective/by-uid/${UUID.randomUUID()}"),
                    EffectiveConfigurationResponse::class.java,
                )
            }
            ex.status shouldBe HttpStatus.NOT_FOUND
        }

        "DELETE effective by uid removes the row and the json-merge S3 cache object" {
            val app = "deleteByUidApp"
            val cfg = "deleteByUidCfg"
            createConfigViaUpload(app, cfg, type = ConfigurationType.DEFAULT)
            createConfigViaUpload(
                app, cfg, body = """{"u":1}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )
            getEffective(app, cfg, VERSION)

            val item = listEffective(appName = app).body()!!.items.single()
            item.strategy shouldBe "json-merge"
            val objectKey = objectKeyOf(app)

            val deleteResponse = client.toBlocking().exchange<Any, Any>(
                HttpRequest.DELETE("/v1/configurations/effective/by-uid/${item.uid}")
            )
            deleteResponse.status shouldBe HttpStatus.NO_CONTENT

            listEffective(appName = app).body()!!.totalCount shouldBe 0

            val s3Missing = shouldThrow<java.util.concurrent.ExecutionException> {
                s3Client.headObject { it.bucket(bucketName).key(objectKey) }.get(10, TimeUnit.SECONDS)
            }
            (s3Missing.cause is software.amazon.awssdk.services.s3.model.NoSuchKeyException) shouldBe true
        }

        "GET after DELETE effective by uid re-creates the json-merge object instead of serving a cached checksum" {
            val app = "recreateAfterDeleteApp"
            val cfg = "recreateAfterDeleteCfg"
            createConfigViaUpload(app, cfg, type = ConfigurationType.DEFAULT)
            createConfigViaUpload(
                app, cfg, body = """{"u":1}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )
            val firstChecksum = getEffective(app, cfg, VERSION).body()!!.checksum
            getEffective(app, cfg, VERSION)
            val objectKey = objectKeyOf(app)
            val item = listEffective(appName = app).body()!!.items.single()

            client.toBlocking().exchange<Any, Any>(HttpRequest.DELETE("/v1/configurations/effective/by-uid/${item.uid}"))

            getEffective(app, cfg, VERSION).body()!!.checksum shouldBe firstChecksum
            s3Client.headObject { it.bucket(bucketName).key(objectKey) }.get(10, TimeUnit.SECONDS)
                .metadata()["content-sha256"] shouldBe firstChecksum
            listEffective(appName = app).body()!!.totalCount shouldBe 1
        }

        "deleting a source drops the effective row and its json-merge cache object" {
            val app = "sourceDeletedApp"
            val cfg = "sourceDeletedCfg"
            createConfigViaUpload(app, cfg, type = ConfigurationType.DEFAULT)
            val userConfig = createConfigViaUpload(
                app, cfg, body = """{"u":1}""", type = ConfigurationType.USER, userUid = CURRENT_USER_UID,
            )
            getEffective(app, cfg, VERSION)

            val item = listEffective(appName = app).body()!!.items.single()
            item.strategy shouldBe "json-merge"
            val objectKey = objectKeyOf(app)

            s3Client.headObject { it.bucket(bucketName).key(objectKey) }.get(10, TimeUnit.SECONDS)

            client.toBlocking().exchange<Any, Any>(HttpRequest.DELETE("/v1/configurations/${userConfig.uid}"))

            listEffective(appName = app).body()!!.totalCount shouldBe 0
            val s3Missing = shouldThrow<java.util.concurrent.ExecutionException> {
                s3Client.headObject { it.bucket(bucketName).key(objectKey) }.get(10, TimeUnit.SECONDS)
            }
            (s3Missing.cause is software.amazon.awssdk.services.s3.model.NoSuchKeyException) shouldBe true
        }

        "DELETE effective by unknown uid returns 404" {
            val ex = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange<Any, Any>(
                    HttpRequest.DELETE("/v1/configurations/effective/by-uid/${UUID.randomUUID()}")
                )
            }
            ex.status shouldBe HttpStatus.NOT_FOUND
        }
    }

    private fun objectKeyOf(appName: String): String {
        val keys = s3Client.listObjectsV2 { it.bucket(bucketName).prefix("effective-configurations/") }
            .get(10, TimeUnit.SECONDS)
            .contents().map { it.key() }
            .filter { it.contains("/$appName/") }
        keys.size shouldBe 1
        return keys.single()
    }

    // --- Helpers ---

    private fun listEffective(
        appName: String? = null,
        configName: String? = null,
        strategy: String? = null,
        userUid: UUID? = null,
        accountUid: UUID? = null,
        searchTerm: String? = null,
        extraParams: List<String> = emptyList(),
    ) = client.toBlocking().exchange(
        HttpRequest.GET<Any>(
            "/v1/configurations/effective?" + buildList {
                appName?.let { add("appName=$it") }
                configName?.let { add("configName=$it") }
                strategy?.let { add("strategy=$it") }
                userUid?.let { add("userUid=$it") }
                accountUid?.let { add("accountUid=$it") }
                searchTerm?.let { add("searchTerm=$it") }
                addAll(extraParams)
            }.joinToString("&")
        ),
        EffectiveConfigurationListResponseDto::class.java,
    )

    private fun getEffective(
        appName: String,
        configName: String,
        maxVersion: String,
        userUid: UUID? = null,
    ) = client.toBlocking().exchange(
        HttpRequest.GET<Any>(
            "/v1/configurations/effective/$appName/$configName?maxVersion=$maxVersion" +
                (userUid?.let { "&userUid=$it" } ?: "")
        ),
        EffectiveConfigurationResponse::class.java,
    ).also {
        // getEffective writes async; block here so list/getByUid see the row.
        kotlinx.coroutines.runBlocking { backgroundTaskManager.awaitPendingWrites() }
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
