package io.smileinspector.configservice.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Value
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.security.authentication.Authentication
import io.micronaut.security.utils.SecurityService
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.coEvery
import io.mockk.every
import io.smileinspector.configservice.auth.context.USER_EMAIL_ATTR
import io.smileinspector.configservice.auth.permission.Permission
import io.smileinspector.configservice.client.UsersApiClient
import io.smileinspector.configservice.client.dto.PermissionsResponseDto
import io.smileinspector.configservice.dto.InstallerSyncResponseDto
import io.smileinspector.configservice.dto.InstallerVersionListResponseDto
import io.smileinspector.configservice.mock.MockUsersApiClientFactory
import io.smileinspector.configservice.postgres.PostgresTestContainer
import io.smileinspector.configservice.s3.S3TestContainer
import software.amazon.awssdk.core.async.AsyncRequestBody
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition
import software.amazon.awssdk.services.dynamodb.model.BillingMode
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement
import software.amazon.awssdk.services.dynamodb.model.KeyType
import software.amazon.awssdk.services.dynamodb.model.ProjectionType
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType
import software.amazon.awssdk.services.s3.S3AsyncClient
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Optional
import java.util.UUID

private const val ROOT = "root-token"
private const val ACCOUNT_ADMIN = "account-admin-token"

// the other controller tests run without security; here the roles are the point too
@MicronautTest(transactional = false, environments = [Environment.TEST])
@Property(name = "micronaut.security.enabled", value = "true")
class InstallersControllerTest(
    @param:Client("/") private val client: HttpClient,
    private val s3: S3AsyncClient,
    private val dynamoDb: DynamoDbAsyncClient,
    private val securityService: SecurityService,
    @Suppress("unused") private val usersApiClient: UsersApiClient,
    @param:Value("\${aws.installers.bucket-name}") private val bucket: String,
    @param:Value("\${aws.dynamodb.app-installers-table}") private val table: String,
) : StringSpec() {

    companion object {
        private val postgresContainer = PostgresTestContainer()
        private val s3TestContainer = S3TestContainer()

        init {
            postgresContainer.start()
            s3TestContainer.start()
        }
    }

    init {
        beforeTest {
            allow(ROOT, Permission.ROOT_ADMIN)
            allow(ACCOUNT_ADMIN, Permission.ACCOUNT_ADMIN)
            signInAs("root@example.com")
            recreateBucket()
            recreateTable()
        }

        "adds the published versions and lists them newest first" {
            // 9 before 56: neither the order of the keys nor of the strings
            publish("1.18.2.9", "2026-12-28T10:00:00Z")
            publish("1.18.2.56", "2026-12-30T08:37:20Z")

            sync().added shouldContainExactlyInAnyOrder listOf("1.18.2.9", "1.18.2.56")

            val items = list().items
            items.map { it.version } shouldBe listOf("1.18.2.56", "1.18.2.9")
            items.first().tag shouldBe "v1.18.2.56-dev"
            items.first().status shouldBe "READY"
            items.first().publishedAt shouldBe "2026-12-30T08:37:20Z"
            items.first().commit shouldBe "abc123"
            items.first().files.map { it.platform } shouldBe listOf("windows-x64", "macos-arm64")
            items.first().files.first().size shouldBe 7L
        }

        "adds only what is new when repeated" {
            publish("1.0.0.1", "2026-12-28T10:00:00Z")
            sync()
            publish("1.0.0.2", "2026-12-29T10:00:00Z")

            sync().added shouldBe listOf("1.0.0.2")
            sync().added shouldBe emptyList()
            list().items.size shouldBe 2
        }

        "waits for the manifest of a release that is still being uploaded" {
            put("releases/v1.0.0.1-dev/hash/SmileInspectorInstaller_v1.0.0.1.exe", "windows")

            sync().pendingTags shouldBe listOf("v1.0.0.1-dev")
            list().items shouldBe emptyList()

            publish("1.0.0.1", "2026-12-28T10:00:00Z")
            sync().added shouldBe listOf("1.0.0.1")
        }

        "marks a version gone from storage as expired and takes it back when it returns" {
            publish("1.0.0.1", "2026-12-28T10:00:00Z")
            sync()
            clearBucket()

            sync().expired shouldBe listOf("1.0.0.1")
            sync().expired shouldBe emptyList()
            list().items.single().status shouldBe "EXPIRED"

            publish("1.0.0.1", "2026-12-28T10:00:00Z")
            sync().added shouldBe listOf("1.0.0.1")
            list().items.single().status shouldBe "READY"
        }

        "records who added a version and who changed it last" {
            val first = "first@example.com"
            val second = "second@example.com"
            val before = Instant.now().truncatedTo(ChronoUnit.MILLIS)
            publish("1.0.0.1", "2026-12-28T10:00:00Z")
            signInAs(first)
            sync()
            val added = list().items.single()
            added.createdBy shouldBe first
            added.updatedBy shouldBe first
            added.updatedAt shouldBe added.createdAt
            (Instant.parse(added.createdAt) in before..Instant.now()) shouldBe true

            signInAs(second)
            sync()
            list().items.single() shouldBe added

            clearBucket()
            sync()
            val expired = list().items.single()
            expired.createdBy shouldBe first
            expired.createdAt shouldBe added.createdAt
            expired.updatedBy shouldBe second
            (Instant.parse(expired.updatedAt) > Instant.parse(added.updatedAt)) shouldBe true

            publish("1.0.0.1", "2026-12-28T10:00:00Z")
            signInAs(first)
            sync()
            val returned = list().items.single()
            returned.status shouldBe "READY"
            returned.createdAt shouldBe added.createdAt
            returned.updatedBy shouldBe first
            (Instant.parse(returned.updatedAt) > Instant.parse(expired.updatedAt)) shouldBe true
        }

        "rejects a bad manifest without losing the good ones" {
            publish("1.0.0.1", "2026-12-28T10:00:00Z")
            put("releases/v1.0.0.2-dev/manifest.json", "{ not json")
            put("releases/v1.0.0.3-dev/manifest.json", manifest("1.0.0.3", "2026-12-28T10:00:00Z"))
            publish("1.0.0.4", "2026-12-28T10:00:00Z", size = 8)
            publish("1.0.0.5", "yesterday")
            put("releases/v1.0.0.6-dev/manifest.json", manifest("1.0.0.1", "2026-12-28T10:00:00Z"))
            put(
                "releases/v1.0.0.7-dev/manifest.json",
                manifest("1.0.0.7", "2026-12-28T10:00:00Z", folder = "releases/v1.0.0.1-dev"),
            )
            put(
                "releases/v1.0.0.8-dev/manifest.json",
                manifest("1.0.0.8", "2026-12-28T10:00:00Z").replace("\"version\":\"1.0.0.8\"", "\"version\":\"1.0.0.1\""),
            )

            val result = sync()

            result.added shouldBe listOf("1.0.0.1")
            val reasons = result.rejected.associate { it.tag to it.reason }
            reasons.size shouldBe 7
            reasons.getValue("v1.0.0.2-dev") shouldContain "cannot be read"
            reasons.getValue("v1.0.0.3-dev") shouldContain "not in the bucket"
            reasons.getValue("v1.0.0.4-dev") shouldContain "the manifest says 8"
            reasons.getValue("v1.0.0.5-dev") shouldContain "is not a time"
            reasons.getValue("v1.0.0.6-dev") shouldContain "of the tag 'v1.0.0.1-dev'"
            reasons.getValue("v1.0.0.7-dev") shouldContain "outside the release"
            reasons.getValue("v1.0.0.8-dev") shouldContain "does not match the tag"
            list().items.map { it.version } shouldBe listOf("1.0.0.1")
        }

        "pages through the versions" {
            (1..5).forEach { publish("1.0.0.$it", "2026-12-2${it}T10:00:00Z") }
            sync()

            val first = list("?limit=2")
            val second = list("?limit=2&cursor=${first.nextCursor}")
            val third = list("?limit=2&cursor=${second.nextCursor}")

            (first.items + second.items + third.items).map { it.version } shouldBe
                listOf("1.0.0.5", "1.0.0.4", "1.0.0.3", "1.0.0.2", "1.0.0.1")
            third.nextCursor shouldBe null
        }

        "refuses a bad page request" {
            statusOf { list("?limit=0") } shouldBe HttpStatus.BAD_REQUEST
            statusOf { list("?limit=101") } shouldBe HttpStatus.BAD_REQUEST
            statusOf { list("?cursor=nonsense") } shouldBe HttpStatus.BAD_REQUEST
        }

        "is for root admins only" {
            // GlobalExceptionHandler answers 401 to a missing role as well
            statusOf { sync(token = ACCOUNT_ADMIN) } shouldBe HttpStatus.UNAUTHORIZED
            statusOf { list(token = ACCOUNT_ADMIN) } shouldBe HttpStatus.UNAUTHORIZED
            statusOf { sync(token = null) } shouldBe HttpStatus.UNAUTHORIZED
        }
    }

    private fun sync(token: String? = ROOT): InstallerSyncResponseDto =
        client.toBlocking().retrieve(
            HttpRequest.POST("/v1/installers/sync", "").apply { token?.let { bearerAuth(it) } },
            InstallerSyncResponseDto::class.java,
        )

    private fun list(query: String = "", token: String = ROOT): InstallerVersionListResponseDto =
        client.toBlocking().retrieve(
            HttpRequest.GET<Any>("/v1/installers$query").bearerAuth(token),
            InstallerVersionListResponseDto::class.java,
        )

    private fun statusOf(request: () -> Unit): HttpStatus = shouldThrow<HttpClientResponseException> { request() }.status

    /** MockSecurityFactory replaces SecurityService, so the user does not come from the token here */
    private fun signInAs(email: String) {
        val authentication = Authentication.build("user", listOf(Permission.ROOT_ADMIN), mapOf(USER_EMAIL_ATTR to email))
        every { securityService.authentication } returns Optional.of(authentication)
    }

    private fun allow(token: String, permission: String) {
        coEvery { MockUsersApiClientFactory.mock.fetchPermissions("Bearer $token") } returns PermissionsResponseDto(
            userUid = UUID.randomUUID(),
            userEmail = "user@example.com",
            disabled = false,
            username = token,
            accountUid = UUID.randomUUID(),
            accountName = "Account",
            permissions = listOf(PermissionsResponseDto.Permission(UUID.randomUUID(), permission)),
        )
    }

    private fun publish(version: String, publishedAt: String, size: Long = 7) {
        val folder = "releases/v$version-dev"
        put("$folder/hash/SmileInspectorInstaller_v$version.exe", "windows")
        put("$folder/hash/SmileInspector_mac_v$version.pkg", "mac")
        put("$folder/manifest.json", manifest(version, publishedAt, size = size))
    }

    private fun manifest(
        version: String,
        publishedAt: String,
        folder: String = "releases/v$version-dev",
        size: Long = 7,
    ): String {
        val exe = "SmileInspectorInstaller_v$version.exe"
        val pkg = "SmileInspector_mac_v$version.pkg"
        return """{"schemaVersion":1,"appName":"SmileInspector","version":"$version","tag":"v$version-dev","environment":"dev",""" +
            """"commit":"abc123","publishedAt":"$publishedAt","files":[""" +
            """{"platform":"windows-x64","name":"$exe","key":"$folder/hash/$exe","size":$size,"sha256":"hash"},""" +
            """{"platform":"macos-arm64","name":"$pkg","key":"$folder/hash/$pkg","size":3,"sha256":"hash"}]}"""
    }

    private fun put(key: String, content: String) {
        s3.putObject({ it.bucket(bucket).key(key) }, AsyncRequestBody.fromString(content)).join()
    }

    private fun recreateBucket() {
        runCatching { s3.createBucket { it.bucket(bucket) }.join() }
        clearBucket()
    }

    private fun clearBucket() {
        s3.listObjectsV2 { it.bucket(bucket) }.join().contents().forEach { item ->
            s3.deleteObject { it.bucket(bucket).key(item.key()) }.join()
        }
    }

    private fun recreateTable() {
        if (table in dynamoDb.listTables().join().tableNames()) dynamoDb.deleteTable { it.tableName(table) }.join()
        dynamoDb.createTable { builder ->
            builder.tableName(table)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(listOf("pk", "sk", "publishedAt").map {
                    AttributeDefinition.builder().attributeName(it).attributeType(ScalarAttributeType.S).build()
                })
                .keySchema(key("pk", KeyType.HASH), key("sk", KeyType.RANGE))
                .globalSecondaryIndexes({ index ->
                    index.indexName("publishedAt-index")
                        .keySchema(key("pk", KeyType.HASH), key("publishedAt", KeyType.RANGE))
                        .projection { it.projectionType(ProjectionType.ALL) }
                })
        }.join()
    }

    private fun key(name: String, type: KeyType): KeySchemaElement =
        KeySchemaElement.builder().attributeName(name).keyType(type).build()
}
