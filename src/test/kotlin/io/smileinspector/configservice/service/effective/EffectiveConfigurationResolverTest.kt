package io.smileinspector.configservice.service.effective

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.model.ConfigVersion
import io.smileinspector.configservice.service.StorageService
import io.smileinspector.configservice.service.validation.JsonConfigurationContentValidator
import java.io.ByteArrayInputStream
import java.time.Instant
import java.util.UUID

class EffectiveConfigurationResolverTest : StringSpec({

    "takes the highest-priority source verbatim when the sources are not all json" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000040"),
            type = ConfigurationType.DEFAULT,
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
        )
        val userConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000041"),
            type = ConfigurationType.USER,
            s3key = "configurations/test-app/1.0.0.0/user/user-uid/test-config",
            mimeType = "image/svg+xml",
            userUid = UUID.fromString("00000000-0000-0000-0000-000000000202"),
        )

        val resolved = resolver.resolve("test-app", "test-config", listOf(defaultConfig, userConfig))

        resolved.strategy shouldBe "direct-override"
        resolved.strategyVersion shouldBe 1
        resolved.type shouldBe userConfig.type.value
        resolved.version shouldBe userConfig.versionString
        resolved.mimeType shouldBe userConfig.mimeType
        resolved.objectKey shouldBe userConfig.s3key
        resolved.checksum shouldBe userConfig.contentSha256
        resolved.sources shouldBe listOf(userConfig)
    }

    "falls back to the account source when the user source is missing" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000045"),
            type = ConfigurationType.DEFAULT,
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
            mimeType = "application/octet-stream",
        )
        val accountConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000046"),
            type = ConfigurationType.ACCOUNT,
            s3key = "configurations/test-app/1.0.0.0/account/account-uid/test-config",
            mimeType = "application/octet-stream",
            accountUid = UUID.fromString("00000000-0000-0000-0000-000000000201"),
        )

        val resolved = resolver.resolve("test-app", "test-config", listOf(defaultConfig, accountConfig))

        resolved.strategy shouldBe "direct-override"
        resolved.objectKey shouldBe accountConfig.s3key
        resolved.sources shouldBe listOf(accountConfig)
    }

    "falls back to the default source when it is the only one" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000047"),
            type = ConfigurationType.DEFAULT,
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
            mimeType = "application/octet-stream",
        )

        val resolved = resolver.resolve("test-app", "test-config", listOf(defaultConfig))

        resolved.strategy shouldBe "direct-override"
        resolved.objectKey shouldBe defaultConfig.s3key
        resolved.sources shouldBe listOf(defaultConfig)
    }

    "rejects an empty source list" {
        val resolver = EffectiveConfigurationResolver(mockk<StorageService>(), JsonConfigurationContentValidator())

        shouldThrow<IllegalArgumentException> { resolver.resolve("test-app", "test-config", emptyList()) }
    }

    "merges when every source is json" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000042"),
            type = ConfigurationType.DEFAULT,
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
        )
        val userConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000043"),
            type = ConfigurationType.USER,
            s3key = "configurations/test-app/1.0.0.0/user/user-uid/test-config",
            userUid = UUID.fromString("00000000-0000-0000-0000-000000000202"),
        )

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            ByteArrayInputStream("""{"theme":"light"}""".toByteArray())
        coEvery { storageService.getObjectInputStream(userConfig.s3key) } returns
            ByteArrayInputStream("""{"theme":"dark"}""".toByteArray())
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } returns Unit

        val resolved = resolver.resolve("test-app", "test-config", listOf(defaultConfig, userConfig))

        resolved.strategy shouldBe "json-merge"
        resolved.type shouldBe "${userConfig.type.value}/merged"
        resolved.sources shouldBe listOf(defaultConfig, userConfig)
    }

    "a single json source still goes through json-merge" {
        val storageService = mockk<StorageService>()
        val resolver = EffectiveConfigurationResolver(storageService, JsonConfigurationContentValidator())
        val defaultConfig = configuration(
            uid = UUID.fromString("00000000-0000-0000-0000-000000000044"),
            type = ConfigurationType.DEFAULT,
            s3key = "configurations/test-app/1.0.0.0/default/test-config",
        )

        coEvery { storageService.headObject(any()) } returns null
        coEvery { storageService.getObjectInputStream(defaultConfig.s3key) } returns
            ByteArrayInputStream("""{"theme":"light"}""".toByteArray())
        coEvery { storageService.uploadBytes(any(), any(), any(), any()) } returns Unit

        resolver.resolve("test-app", "test-config", listOf(defaultConfig)).strategy shouldBe "json-merge"
    }
})

private fun configuration(
    uid: UUID,
    type: ConfigurationType,
    s3key: String,
    mimeType: String = "application/json",
    accountUid: UUID? = null,
    userUid: UUID? = null,
): Configuration {
    val parsedVersion = ConfigVersion.parse("1.0.0.0")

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
        modifiedByUid = UUID.fromString("00000000-0000-0000-0000-000000000001"),
    )
}
