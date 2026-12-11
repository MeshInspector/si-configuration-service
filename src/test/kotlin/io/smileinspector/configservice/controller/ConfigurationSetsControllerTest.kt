package io.smileinspector.configservice.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.micronaut.context.annotation.Value
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.clearMocks
import io.mockk.coVerify
import kotlinx.coroutines.runBlocking
import com.fasterxml.jackson.databind.ObjectMapper
import io.smileinspector.configservice.dto.CompleteUploadRequestDto
import io.smileinspector.configservice.dto.ConfigurationResponseDto
import io.smileinspector.configservice.dto.ConfigurationSetListResponseDto
import io.smileinspector.configservice.dto.ConfigurationSetResponseDto
import io.smileinspector.configservice.dto.CopyConfigurationRequestDto
import io.smileinspector.configservice.dto.CreateConfigurationRequestDto
import io.smileinspector.configservice.dto.InitiateUploadResponseDto
import io.smileinspector.configservice.dto.CreateConfigurationSetRequestDto
import io.smileinspector.configservice.dto.UpdateConfigurationSetRequestDto
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.mock.MockUsersApiClientFactory
import io.smileinspector.configservice.postgres.PostgresTestContainer
import io.smileinspector.configservice.repository.ConfigurationRepository
import io.smileinspector.configservice.s3.S3TestContainer
import software.amazon.awssdk.core.async.AsyncRequestBody
import software.amazon.awssdk.services.s3.S3AsyncClient
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

@MicronautTest(transactional = false, environments = [Environment.TEST])
class ConfigurationSetsControllerTest(
    @param:Client("/") private val client: HttpClient,
    private val testStateCleaner: TestStateCleaner,
    private val configurationRepository: ConfigurationRepository,
    private val s3Client: S3AsyncClient,
    @param:Value("\${aws.s3.bucket-name}") private val bucketName: String,
) : StringSpec() {

    companion object {
        private val postgresContainer = PostgresTestContainer()
        private val s3TestContainer = S3TestContainer()

        // the account the mocked users api ties the current user to
        private val ACCOUNT_UID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000002")
        private val EMILY_UID: UUID = UUID.fromString("00000000-0000-0000-0000-0000000000e1")
        private val FRANK_UID: UUID = UUID.fromString("00000000-0000-0000-0000-0000000000f1")

        init {
            postgresContainer.start()
            s3TestContainer.start()
        }
    }

    init {
        beforeEach { testStateCleaner.resetState() }
        afterEach { testStateCleaner.resetState() }

        "creates a set and returns it with no members yet" {
            val created = createSet()

            created.name shouldBe "Miller Aligner"
            created.version shouldBe "1.0.0.0"
            created.type shouldBe "default"
            created.appNames shouldBe listOf("Application", "Doctor viewer")
            created.configurations.shouldBeEmpty()

            val fetched = client.toBlocking().exchange(
                HttpRequest.GET<Any>("/v1/configuration-sets/${created.uid}"),
                ConfigurationSetResponseDto::class.java,
            )
            fetched.status shouldBe HttpStatus.OK
            fetched.body()!!.uid shouldBe created.uid
        }

        "resolves the target account of an ACCOUNT-scoped set" {
            val set = createSet(type = ConfigurationType.ACCOUNT, accountUid = ACCOUNT_UID)

            set.accountUid shouldBe ACCOUNT_UID
            set.account?.uid shouldBe ACCOUNT_UID
            set.account?.name shouldBe "Account $ACCOUNT_UID"

            val fetched = client.toBlocking().exchange(
                HttpRequest.GET<Any>("/v1/configuration-sets/${set.uid}"),
                ConfigurationSetResponseDto::class.java,
            ).body()!!
            fetched.account?.name shouldBe "Account $ACCOUNT_UID"

            listSets().items.single { it.uid == set.uid }.account?.name shouldBe "Account $ACCOUNT_UID"
        }

        "leaves account null for a set that targets no account" {
            val set = createSet(type = ConfigurationType.DEFAULT)

            set.account shouldBe null
        }

        "resolves the target user of a USER-scoped set" {
            val created = createSet(type = ConfigurationType.USER, userUid = EMILY_UID)

            val fetched = client.toBlocking().exchange(
                HttpRequest.GET<Any>("/v1/configuration-sets/${created.uid}"),
                ConfigurationSetResponseDto::class.java,
            ).body()!!

            fetched.userUid shouldBe EMILY_UID
            fetched.user?.uid shouldBe EMILY_UID
            fetched.user?.email shouldBe "test@test.com"
        }

        "leaves user null for a set that targets nobody" {
            val created = createSet()

            client.toBlocking().exchange(
                HttpRequest.GET<Any>("/v1/configuration-sets/${created.uid}"),
                ConfigurationSetResponseDto::class.java,
            ).body()!!.user shouldBe null
        }

        "a member inherits the set version, type and scope, and comes back with the set" {
            val set = createSet(version = "2.1.0.0", appNames = listOf("Application"))

            // version and type are deliberately wrong in the request - the set must win
            val member = createMember(
                setUid = set.uid,
                appName = "Application",
                configName = "customization-theme",
                version = "9.9.9.9",
                type = ConfigurationType.USER,
            )

            member.version shouldBe "2.1.0.0"
            member.type shouldBe "default"

            val fetched = client.toBlocking().exchange(
                HttpRequest.GET<Any>("/v1/configuration-sets/${set.uid}"),
                ConfigurationSetResponseDto::class.java,
            ).body()!!
            fetched.configurations.map { it.configName } shouldBe listOf("customization-theme")
            fetched.configurations.single().downloadUrl.shouldNotBeNull()
        }

        "rejects a member whose appName is not one of the set apps" {
            val set = createSet(appNames = listOf("Application"))

            val error = shouldThrow<HttpClientResponseException> {
                createMember(setUid = set.uid, appName = "Patient viewer", configName = "customization-theme")
            }
            error.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY
        }

        "a member reports its set and cannot be deleted on its own" {
            val set = createSet(appNames = listOf("Application"))
            val member = createMember(setUid = set.uid, appName = "Application", configName = "AppConfigDiff.json")

            member.configurationSetUid shouldBe set.uid

            val error = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.DELETE<Any>("/v1/configurations/${member.uid}"),
                    Any::class.java,
                )
            }
            error.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY
            objectExistsInS3(s3KeyOf(member.uid)).shouldBeTrue()
        }

        "removing a configuration from a set drops it for every app" {
            val set = createSet(appNames = listOf("Application", "Doctor viewer"))
            val logoApp = createMember(setUid = set.uid, appName = "Application", configName = "IconsDiff.zip")
            val logoViewer = createMember(setUid = set.uid, appName = "Doctor viewer", configName = "IconsDiff.zip")
            val theme = createMember(setUid = set.uid, appName = "Application", configName = "AppConfigDiff.json")
            val logoKeys = listOf(s3KeyOf(logoApp.uid), s3KeyOf(logoViewer.uid))

            client.toBlocking().exchange(
                HttpRequest.DELETE<Any>("/v1/configuration-sets/${set.uid}/configurations?configName=IconsDiff.zip"),
                Any::class.java,
            ).status shouldBe HttpStatus.NO_CONTENT

            val fetched = client.toBlocking().exchange(
                HttpRequest.GET<Any>("/v1/configuration-sets/${set.uid}"),
                ConfigurationSetResponseDto::class.java,
            ).body()!!
            fetched.configurations.map { it.uid } shouldBe listOf(theme.uid)
            logoKeys.forEach { objectExistsInS3(it).shouldBeFalse() }
        }

        "deleting by name up to a version leaves set members alone" {
            val set = createSet(appNames = listOf("Application"))
            val member = createMember(setUid = set.uid, appName = "Application", configName = "AppConfigDiff.json")

            val error = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange<Any, Any>(
                    HttpRequest.DELETE("/v1/configurations/effective/Application/AppConfigDiff.json?maxVersion=9.9.9.9"),
                )
            }
            error.status shouldBe HttpStatus.NOT_FOUND

            val fetched = client.toBlocking().exchange(
                HttpRequest.GET<Any>("/v1/configuration-sets/${set.uid}"),
                ConfigurationSetResponseDto::class.java,
            ).body()!!
            fetched.configurations.map { it.uid } shouldBe listOf(member.uid)
            objectExistsInS3(s3KeyOf(member.uid)).shouldBeTrue()
        }

        "rejects a second set with the same natural key" {
            createSet(name = "Twice", version = "4.0.0.0")

            val error = shouldThrow<HttpClientResponseException> {
                createSet(name = "Twice", version = "4.0.0.0")
            }
            error.status shouldBe HttpStatus.CONFLICT
        }

        "rejects an app name that is blank" {
            val error = shouldThrow<HttpClientResponseException> {
                createSet(appNames = listOf("  "))
            }
            error.status shouldBe HttpStatus.BAD_REQUEST
        }

        "a member matches its set app even when the request pads it" {
            val set = createSet(appNames = listOf(" Application "))

            val member = createMember(setUid = set.uid, appName = " Application ", configName = "AppConfigDiff.json")

            member.appName shouldBe "Application"
        }

        "patch answers with the modifiedAt it stored" {
            val set = createSet(name = "Before")

            val updated = patchSet(set.uid, UpdateConfigurationSetRequestDto(name = "After"))

            updated.modifiedAt shouldNotBe set.modifiedAt
        }

        "a configuration created without a set is unaffected" {
            val standalone = createMember(
                setUid = null,
                appName = "Application",
                configName = "standalone",
                version = "3.0.0.0",
            )

            standalone.version shouldBe "3.0.0.0"
        }

        "lists sets and filters by name" {
            createSet(name = "Alpha Preset")
            createSet(name = "Beta Preset", version = "2.0.0.0")

            listSets().totalCount shouldBe 2
            listSets(searchTerm = "alpha").items.map { it.name } shouldBe listOf("Alpha Preset")
        }

        "sorts the list by version" {
            createSet(name = "Middle", version = "2.5.0.0")
            createSet(name = "New", version = "10.0.0.0")
            createSet(name = "Old", version = "1.0.0.0")

            // element-wise on the int[] column, so 10 must outrank 2 rather than sort as a string
            listSetsSorted("version,desc").items.map { it.version } shouldBe
                listOf("10.0.0.0", "2.5.0.0", "1.0.0.0")
            listSetsSorted("version,asc").items.map { it.version } shouldBe
                listOf("1.0.0.0", "2.5.0.0", "10.0.0.0")
        }

        "rejects a sort on a field the set does not have" {
            val exception = shouldThrow<HttpClientResponseException> { listSetsSorted("updatedAt,desc") }

            exception.status shouldBe HttpStatus.BAD_REQUEST
        }

        "filters the list by a version range" {
            createSet(name = "Old", version = "1.0.0.0")
            createSet(name = "Middle", version = "2.5.0.0")
            createSet(name = "New", version = "3.0.0.0")

            listSets(versionMin = "2").items.map { it.name } shouldContainExactlyInAnyOrder listOf("Middle", "New")
            listSets(versionMax = "2.5").items.map { it.name } shouldContainExactlyInAnyOrder listOf("Old", "Middle")
            listSets(versionMin = "2", versionMax = "2.9").items.map { it.name } shouldBe listOf("Middle")
        }

        "list does not include member configurations" {
            val set = createSet(appNames = listOf("Application"))
            createMember(setUid = set.uid, appName = "Application", configName = "customization-theme")

            listSets().items.single().configurations.shouldBeEmpty()
        }

        "list resolves every target user in one call" {
            createSet(name = "For Emily", type = ConfigurationType.USER, userUid = EMILY_UID)
            createSet(name = "For Frank", type = ConfigurationType.USER, userUid = FRANK_UID)
            clearMocks(MockUsersApiClientFactory.mock, answers = false)

            val rows = listSets().items.associateBy { it.name }

            rows.getValue("For Emily").user?.uid shouldBe EMILY_UID
            rows.getValue("For Frank").user?.uid shouldBe FRANK_UID
            coVerify(exactly = 1) { MockUsersApiClientFactory.mock.getUsersByUids(any()) }
        }

        "list does not call UMS when no set targets a user" {
            createSet(name = "Global")
            clearMocks(MockUsersApiClientFactory.mock, answers = false)

            listSets().items.single().user shouldBe null

            coVerify(exactly = 0) { MockUsersApiClientFactory.mock.getUsersByUids(any()) }
        }

        "deleting a set removes its members and their stored objects" {
            val set = createSet(appNames = listOf("Application"))
            val member = createMember(setUid = set.uid, appName = "Application", configName = "customization-theme")
            val memberKey = s3KeyOf(member.uid)
            objectExistsInS3(memberKey) shouldBe true

            val deleted = client.toBlocking().exchange<Any, Any>(
                HttpRequest.DELETE("/v1/configuration-sets/${set.uid}")
            )
            deleted.status shouldBe HttpStatus.NO_CONTENT

            shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.GET<Any>("/v1/configurations/${member.uid}"),
                    ConfigurationResponseDto::class.java,
                )
            }.status shouldBe HttpStatus.NOT_FOUND

            objectExistsInS3(memberKey) shouldBe false
        }

        "renames a set without touching its members" {
            val set = createSet(name = "Before", appNames = listOf("Application"))
            val member = createMember(setUid = set.uid, appName = "Application", configName = "customization-theme")

            val updated = patchSet(set.uid, UpdateConfigurationSetRequestDto(name = "After"))

            updated.name shouldBe "After"
            updated.version shouldBe set.version
            updated.configurations.map { it.uid } shouldBe listOf(member.uid)
        }

        "rejects a patch that would leave the set targeting no app" {
            val set = createSet(appNames = listOf("Application"))
            val member = createMember(setUid = set.uid, appName = "Application", configName = "AppConfigDiff.json")

            val error = shouldThrow<HttpClientResponseException> {
                patchSet(set.uid, UpdateConfigurationSetRequestDto(appNames = emptyList()))
            }
            error.status shouldBe HttpStatus.BAD_REQUEST

            objectExistsInS3(s3KeyOf(member.uid)).shouldBeTrue()
        }

        "rejects a patch that would blank the name" {
            val set = createSet(name = "Before")

            val error = shouldThrow<HttpClientResponseException> {
                patchSet(set.uid, UpdateConfigurationSetRequestDto(name = "   "))
            }
            error.status shouldBe HttpStatus.BAD_REQUEST
        }

        "dropping an app deletes that app members and their stored objects" {
            val set = createSet(appNames = listOf("Application", "Doctor viewer"))
            val keep = createMember(setUid = set.uid, appName = "Application", configName = "customization-theme")
            val drop = createMember(setUid = set.uid, appName = "Doctor viewer", configName = "customization-theme")
            val droppedKey = s3KeyOf(drop.uid)

            val updated = patchSet(set.uid, UpdateConfigurationSetRequestDto(appNames = listOf("Application")))

            updated.appNames shouldBe listOf("Application")
            updated.configurations.map { it.uid } shouldBe listOf(keep.uid)
            objectExistsInS3(droppedKey) shouldBe false
            objectExistsInS3(s3KeyOf(keep.uid)) shouldBe true
        }

        "returns 404 for an unknown set" {
            val error = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.GET<Any>("/v1/configuration-sets/${UUID.randomUUID()}"),
                    ConfigurationSetResponseDto::class.java,
                )
            }
            error.status shouldBe HttpStatus.NOT_FOUND
        }

        "rejects a version that is not four parts" {
            val error = shouldThrow<HttpClientResponseException> { createSet(version = "1.0.0") }

            error.status shouldBe HttpStatus.BAD_REQUEST
        }

        "a configuration copied into a set takes the set's version and becomes a member" {
            val source = createMember(null, "Application", "lib.zip")
            val target = createSet(name = "Next release", version = "2.0.0.0")

            val copied = copyConfig(
                source.uid,
                CopyConfigurationRequestDto(appName = "Doctor viewer", configurationSetUid = target.uid),
            )

            copied.version shouldBe "2.0.0.0"
            copied.appName shouldBe "Doctor viewer"
            copied.configurationSetUid shouldBe target.uid
            fetchSet(target.uid).configurations.map { it.uid } shouldBe listOf(copied.uid)
        }

        "refuses to copy a configuration into a set under an app it does not target" {
            val source = createMember(null, "Application", "lib.zip")
            val target = createSet(name = "Next release", version = "2.0.0.0", appNames = listOf("Application"))

            val error = shouldThrow<HttpClientResponseException> {
                copyConfig(
                    source.uid,
                    CopyConfigurationRequestDto(appName = "Doctor viewer", configurationSetUid = target.uid),
                )
            }

            error.status shouldBe HttpStatus.UNPROCESSABLE_ENTITY
        }
    }

    private fun copyConfig(uid: UUID, request: CopyConfigurationRequestDto): ConfigurationResponseDto =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/configurations/$uid/copy", request),
            ConfigurationResponseDto::class.java,
        ).body()!!

    private fun fetchSet(uid: UUID): ConfigurationSetResponseDto =
        client.toBlocking().exchange(
            HttpRequest.GET<Any>("/v1/configuration-sets/$uid"),
            ConfigurationSetResponseDto::class.java,
        ).body()!!

    private fun createSet(
        name: String = "Miller Aligner",
        version: String = "1.0.0.0",
        type: ConfigurationType = ConfigurationType.DEFAULT,
        appNames: List<String> = listOf("Application", "Doctor viewer"),
        accountUid: UUID? = null,
        userUid: UUID? = null,
    ): ConfigurationSetResponseDto = client.toBlocking().exchange(
        HttpRequest.POST(
            "/v1/configuration-sets",
            CreateConfigurationSetRequestDto(
                name = name,
                version = version,
                type = type,
                appNames = appNames,
                accountUid = accountUid,
                userUid = userUid,
            ),
        ),
        ConfigurationSetResponseDto::class.java,
    ).body()!!

    private fun patchSet(uid: UUID, request: UpdateConfigurationSetRequestDto): ConfigurationSetResponseDto =
        client.toBlocking().exchange(
            HttpRequest.PATCH("/v1/configuration-sets/$uid", request),
            ConfigurationSetResponseDto::class.java,
        ).body()!!

    private fun s3KeyOf(configUid: UUID): String =
        runBlocking { configurationRepository.findByUid(configUid)!!.s3key }

    private fun objectExistsInS3(key: String): Boolean = try {
        s3Client.headObject { it.bucket(bucketName).key(key) }.get(30, TimeUnit.SECONDS)
        true
    } catch (e: ExecutionException) {
        false
    }

    private fun listSetsSorted(sort: String): ConfigurationSetListResponseDto =
        client.toBlocking().exchange(
            HttpRequest.GET<Any>("/v1/configuration-sets?sort=$sort"),
            ConfigurationSetListResponseDto::class.java,
        ).body()!!

    private fun listSets(
        searchTerm: String? = null,
        versionMin: String? = null,
        versionMax: String? = null,
    ): ConfigurationSetListResponseDto {
        val params = listOfNotNull(
            searchTerm?.let { "searchTerm=$it" },
            versionMin?.let { "versionMin=$it" },
            versionMax?.let { "versionMax=$it" },
        )
        val query = if (params.isEmpty()) "" else "?" + params.joinToString("&")
        return client.toBlocking().exchange(
            HttpRequest.GET<Any>("/v1/configuration-sets$query"),
            ConfigurationSetListResponseDto::class.java,
        ).body()!!
    }

    private fun createMember(
        setUid: UUID?,
        appName: String,
        configName: String,
        version: String = "1.0.0.0",
        type: ConfigurationType = ConfigurationType.DEFAULT,
        body: String = """{"Accent":"#7C3AED"}""",
    ): ConfigurationResponseDto {
        val initiate = client.toBlocking().exchange(
            HttpRequest.POST(
                "/v1/configurations/uploads/presigned-urls",
                CreateConfigurationRequestDto(
                    appName = appName,
                    configName = configName,
                    version = version,
                    mimeType = "application/json",
                    type = type,
                    configurationSetUid = setUid,
                ),
            ),
            InitiateUploadResponseDto::class.java,
        ).body()!!
        putToS3(decodeS3Key(initiate.uploadToken), body.toByteArray(), "application/json")
        return client.toBlocking().exchange(
            HttpRequest.POST("/v1/configurations/uploads/complete", CompleteUploadRequestDto(initiate.uploadToken)),
            ConfigurationResponseDto::class.java,
        ).body()!!
    }

    private fun putToS3(s3key: String, content: ByteArray, mimeType: String) {
        s3Client.putObject(
            { it.bucket(bucketName).key(s3key).contentType(mimeType) },
            AsyncRequestBody.fromBytes(content),
        ).get(30, TimeUnit.SECONDS)
    }

    private fun decodeS3Key(uploadToken: String): String {
        val payloadJson = String(
            Base64.getUrlDecoder().decode(uploadToken.substringBefore(".")),
            StandardCharsets.UTF_8,
        )
        return ObjectMapper().readTree(payloadJson)["s3key"].asText()
    }
}
