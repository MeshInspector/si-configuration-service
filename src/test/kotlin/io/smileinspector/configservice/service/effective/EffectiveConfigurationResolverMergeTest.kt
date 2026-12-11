package io.smileinspector.configservice.service.effective

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.json.JsonMapper
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.model.ConfigVersion
import io.smileinspector.configservice.service.StorageService
import io.smileinspector.configservice.service.StoredObjectHead
import io.smileinspector.configservice.service.validation.JsonConfigurationContentValidator
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import java.io.ByteArrayInputStream
import java.time.Instant
import java.util.UUID

class EffectiveConfigurationResolverMergeTest : StringSpec({
    val objectMapper: ObjectMapper = JsonMapper.builder().build()

    "should merge json sources in default account user order and upload the merged object" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000010"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
        )
        val accountConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000011"),
            type = ConfigurationType.ACCOUNT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/account/account-uid/test-config",
            accountUid = UUID.fromString("00000000-0000-0000-0000-000000000101")
        )
        val userConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000012"),
            type = ConfigurationType.USER,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/user/user-uid/test-config",
            userUid = UUID.fromString("00000000-0000-0000-0000-000000000102")
        )
        val uploads = mutableListOf<Pair<String, ByteArray>>()

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            jsonInputStream("""{"theme":"light","nested":{"defaultOnly":true,"shared":"default"},"list":[1]}""")
        coEvery { storageService.getObjectInputStream(accountConfig.s3key) } returns
            jsonInputStream("""{"nested":{"accountOnly":true,"shared":"account"},"list":[2],"accountFlag":true}""")
        coEvery { storageService.getObjectInputStream(userConfig.s3key) } returns
            jsonInputStream("""{"nested":{"shared":"user"},"userFlag":true}""")
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } answers {
            uploads += firstArg<String>() to secondArg<ByteArray>()
        }

        val resolved = resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, accountConfig, userConfig),
        )

        resolved.strategy shouldBe "json-merge"
        resolved.strategyVersion shouldBe 1
        resolved.type shouldBe "${userConfig.type.value}/merged"
        resolved.version shouldBe "${userConfig.versionString}/merged"
        resolved.objectKey shouldStartWith "effective-configurations/json-merge/v1/test-app/test-config/"
        resolved.objectKey shouldEndWith ".json"
        resolved.sources.map { it.type } shouldBe listOf(
            ConfigurationType.DEFAULT,
            ConfigurationType.ACCOUNT,
            ConfigurationType.USER
        )

        uploads.size shouldBe 1
        val (mergedKey, mergedBytes) = uploads.single()
        mergedKey shouldBe resolved.objectKey
        objectMapper.readTree(mergedBytes) shouldBe objectMapper.readTree(
            """{"accountFlag":true,"list":[2],"nested":{"accountOnly":true,"defaultOnly":true,"shared":"user"},"theme":"light","userFlag":true}"""
        )
    }

    "should reuse cached merged object when it already exists in S3" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000020"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
        )

        coEvery { storageService.headObject(any()) } returns StoredObjectHead(mapOf("content-sha256" to "cached-content-sha256"), Instant.now())

        val resolved = resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, null, null),
        )

        resolved.strategy shouldBe "json-merge"
        resolved.type shouldBe "${defaultConfig.type.value}/merged"
        resolved.version shouldBe "${defaultConfig.versionString}/merged"
        resolved.objectKey shouldStartWith "effective-configurations/json-merge/v1/test-app/test-config/"
        resolved.checksum shouldBe "cached-content-sha256"
        coVerify(exactly = 1) { storageService.headObject(any()) }
        coVerify(exactly = 0) { storageService.getObjectInputStream(any()) }
        coVerify(exactly = 0) { storageService.uploadBytes(any(), any(), any(), any()) }
    }

    "should parse json sources with comments and write canonical json without comments" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000061"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
            mimeType = "application/json"
        )
        val accountConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000062"),
            type = ConfigurationType.ACCOUNT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/account/account-uid/test-config",
            accountUid = UUID.fromString("00000000-0000-0000-0000-000000000401"),
            mimeType = "application/json"
        )
        val userConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000063"),
            type = ConfigurationType.USER,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/user/user-uid/test-config",
            userUid = UUID.fromString("00000000-0000-0000-0000-000000000402"),
            mimeType = "application/json"
        )
        val uploads = mutableListOf<Pair<String, ByteArray>>()

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns jsonInputStream(
            """
            {
              // default level comment
              "theme": "light",
              "nested": {
                "shared": "default",
                "baseOnly": true // inline comment
              }
            }
            """.trimIndent()
        )
        coEvery { storageService.getObjectInputStream(accountConfig.s3key) } returns jsonInputStream(
            """
            {
              /* account block comment */
              "nested": {
                "shared": "account",
                "accountOnly": true
              }
            }
            """.trimIndent()
        )
        coEvery { storageService.getObjectInputStream(userConfig.s3key) } returns jsonInputStream(
            """
            {
              # yaml style comment
              "nested": {
                "shared": "user"
              },
              "userOnly": true
            }
            """.trimIndent()
        )
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } answers {
            uploads += firstArg<String>() to secondArg<ByteArray>()
        }

        val resolved = resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, accountConfig, userConfig),
        )

        resolved.strategy shouldBe "json-merge"
        resolved.type shouldBe "${userConfig.type.value}/merged"
        resolved.version shouldBe "${userConfig.versionString}/merged"
        resolved.mimeType shouldBe "application/json"
        val mergedUpload = uploads.first { (key, _) -> key.endsWith(".json") }
        val mergedJson = mergedUpload.second.toString(Charsets.UTF_8)
        mergedJson.contains("//") shouldBe false
        mergedJson.contains("/*") shouldBe false
        mergedJson.contains("# yaml") shouldBe false
        objectMapper.readTree(mergedUpload.second) shouldBe objectMapper.readTree(
            """{"nested":{"accountOnly":true,"baseOnly":true,"shared":"user"},"theme":"light","userOnly":true}"""
        )
    }

    "should parse single-quoted strings and write canonical json" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000071"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
            mimeType = "application/json"
        )
        val uploads = mutableListOf<Pair<String, ByteArray>>()

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            jsonInputStream("""{'message':'hello','nested':{'quoted':'single'}}""")
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } answers {
            uploads += firstArg<String>() to secondArg<ByteArray>()
        }

        resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, null, null),
        )

        val mergedUpload = uploads.first { (key, _) -> key.endsWith(".json") }
        objectMapper.readTree(mergedUpload.second) shouldBe objectMapper.readTree(
            """{"message":"hello","nested":{"quoted":"single"}}"""
        )
    }

    "should parse unquoted field names and write canonical json" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000072"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
            mimeType = "application/json"
        )
        val uploads = mutableListOf<Pair<String, ByteArray>>()

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            jsonInputStream("""{unquoted:"value",nested:{child:true}}""")
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } answers {
            uploads += firstArg<String>() to secondArg<ByteArray>()
        }

        resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, null, null),
        )

        val mergedUpload = uploads.first { (key, _) -> key.endsWith(".json") }
        objectMapper.readTree(mergedUpload.second) shouldBe objectMapper.readTree(
            """{"nested":{"child":true},"unquoted":"value"}"""
        )
    }

    "should parse plus-prefixed numbers and write canonical json" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000073"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
            mimeType = "application/json"
        )
        val uploads = mutableListOf<Pair<String, ByteArray>>()

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            jsonInputStream("""{"value":+1,"nested":{"plus":+2.5}}""")
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } answers {
            uploads += firstArg<String>() to secondArg<ByteArray>()
        }

        resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, null, null),
        )

        val mergedUpload = uploads.first { (key, _) -> key.endsWith(".json") }
        objectMapper.readTree(mergedUpload.second) shouldBe objectMapper.readTree(
            """{"nested":{"plus":2.5},"value":1}"""
        )
    }

    "should parse leading decimal point numbers and write canonical json" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000074"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
            mimeType = "application/json"
        )
        val uploads = mutableListOf<Pair<String, ByteArray>>()

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            jsonInputStream("""{"ratio":.5,"nested":{"fraction":.25}}""")
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } answers {
            uploads += firstArg<String>() to secondArg<ByteArray>()
        }

        resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, null, null),
        )

        val mergedUpload = uploads.first { (key, _) -> key.endsWith(".json") }
        objectMapper.readTree(mergedUpload.second) shouldBe objectMapper.readTree(
            """{"nested":{"fraction":0.25},"ratio":0.5}"""
        )
    }

    "should parse trailing decimal point numbers and write canonical json" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000075"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
            mimeType = "application/json"
        )
        val uploads = mutableListOf<Pair<String, ByteArray>>()

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            jsonInputStream("""{"whole":5.,"nested":{"alsoWhole":2.}}""")
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } answers {
            uploads += firstArg<String>() to secondArg<ByteArray>()
        }

        resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, null, null),
        )

        val mergedUpload = uploads.first { (key, _) -> key.endsWith(".json") }
        objectMapper.readTree(mergedUpload.second) shouldBe objectMapper.readTree(
            """{"nested":{"alsoWhole":2.0},"whole":5.0}"""
        )
    }

    "should reject unsupported json5 hex numbers" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000076"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
            mimeType = "application/json"
        )

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns jsonInputStream("""{"hex":0xdecaf}""")

        val exception = io.kotest.assertions.throwables.shouldThrow<IllegalStateException> {
            resolver.resolve(
                "test-app",
                "test-config",
                listOfNotNull(defaultConfig, null, null),
            )
        }

        exception.message shouldBe "Stored JSON configuration ${defaultConfig.uid} contains invalid JSON content"
    }

    "should deep merge nested objects up to max merge depth" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000081"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
        )
        val userConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000082"),
            type = ConfigurationType.USER,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/user/user-uid/test-config",
            userUid = UUID.fromString("00000000-0000-0000-0000-000000000501")
        )
        val uploads = mutableListOf<Pair<String, ByteArray>>()

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            jsonInputStream(nestedObjectJson(depth = 10, leafField = "baseValue"))
        coEvery { storageService.getObjectInputStream(userConfig.s3key) } returns
            jsonInputStream(nestedObjectJson(depth = 10, leafField = "overrideValue"))
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } answers {
            uploads += firstArg<String>() to secondArg<ByteArray>()
        }

        val resolved = resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, null, userConfig),
        )

        resolved.strategy shouldBe "json-merge"
        resolved.type shouldBe "${userConfig.type.value}/merged"
        resolved.version shouldBe "${userConfig.versionString}/merged"
        val mergedUpload = uploads.first { (key, _) -> key.endsWith(".json") }
        objectMapper.readTree(mergedUpload.second) shouldBe objectMapper.readTree(
            nestedObjectJson(depth = 10, leafField = "baseValue", extraLeafField = "overrideValue")
        )
    }

    "should override nested subtree when max merge depth is exceeded" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000091"),
            type = ConfigurationType.DEFAULT,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
        )
        val userConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000092"),
            type = ConfigurationType.USER,
            version = "1.0.0.0",
            s3key = "configurations/test-app/1.0.0.0/user/user-uid/test-config",
            userUid = UUID.fromString("00000000-0000-0000-0000-000000000601")
        )
        val uploads = mutableListOf<Pair<String, ByteArray>>()

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            jsonInputStream(nestedObjectJson(depth = 11, leafField = "baseValue"))
        coEvery { storageService.getObjectInputStream(userConfig.s3key) } returns
            jsonInputStream(nestedObjectJson(depth = 11, leafField = "overrideValue"))
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } answers {
            uploads += firstArg<String>() to secondArg<ByteArray>()
        }

        val resolved = resolver.resolve(
            "test-app",
            "test-config",
            listOfNotNull(defaultConfig, null, userConfig),
        )

        resolved.strategy shouldBe "json-merge"
        resolved.type shouldBe "${userConfig.type.value}/merged"
        resolved.version shouldBe "${userConfig.versionString}/merged"
        val mergedUpload = uploads.first { (key, _) -> key.endsWith(".json") }
        objectMapper.readTree(mergedUpload.second) shouldBe objectMapper.readTree(
            nestedObjectJson(depth = 11, leafField = "overrideValue")
        )
    }
})

private fun configuration(
    uid: UUID,
    type: ConfigurationType,
    version: String,
    s3key: String,
    accountUid: UUID? = null,
    userUid: UUID? = null,
    mimeType: String = "application/json",
): Configuration {
    val parsedVersion = ConfigVersion.parse(version)

    return Configuration(
        id = 1,
        uid = uid,
        version = parsedVersion.toIntArray(),
        appName = "test-app",
        type = type,
        accountUid = accountUid,
        userUid = userUid,
        configName = "test-config",
        s3key = s3key,
        mimeType = mimeType,
        contentSha256 = uid.toString().replace("-", "").repeat(2),
        createdAt = Instant.parse("2026-01-01T00:00:00Z"),
        modifiedAt = Instant.parse("2026-01-01T00:00:00Z"),
        createdByUid = UUID.fromString("00000000-0000-0000-0000-000000000001"),
        modifiedByUid = UUID.fromString("00000000-0000-0000-0000-000000000001")
    )
}

private fun nestedObjectJson(
    depth: Int,
    leafField: String,
    extraLeafField: String? = null,
): String {
    val openLevels = (1..depth).joinToString(separator = "") { level -> """"level$level":{""" }
    val leafFields = buildList {
        add(""""$leafField":true""")
        extraLeafField?.let { add(""""$it":true""") }
    }.joinToString(separator = ",")
    val closeLevels = "}".repeat(depth)

    return "{$openLevels$leafFields$closeLevels}"
}

private fun jsonInputStream(content: String): ByteArrayInputStream {
    return ByteArrayInputStream(content.toByteArray(Charsets.UTF_8))
}
