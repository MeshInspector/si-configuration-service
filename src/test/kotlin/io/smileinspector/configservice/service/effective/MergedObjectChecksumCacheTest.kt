package io.smileinspector.configservice.service.effective

import com.github.benmanes.caffeine.cache.Ticker
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.service.StorageService
import io.smileinspector.configservice.service.StoredObjectHead
import io.smileinspector.configservice.service.validation.JsonConfigurationContentValidator
import java.io.ByteArrayInputStream
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

private val NOW: Instant = Instant.parse("2026-11-20T12:00:00Z")
private val SHA = "c".repeat(64)

private class FakeTicker : Ticker {
    val nanos = AtomicLong()
    override fun read(): Long = nanos.get()
    fun advance(duration: Duration) = nanos.addAndGet(duration.toNanos())
}

private fun cache(ticker: Ticker = FakeTicker()) =
    MergedObjectChecksumCache(Clock.fixed(NOW, ZoneOffset.UTC), ticker)

class MergedObjectChecksumCacheTest : StringSpec({

    "returns a remembered checksum" {
        val cache = cache()
        cache.remember("k", SHA, storedAt = NOW.minus(Duration.ofDays(1)))
        cache.get("k") shouldBe SHA
    }

    "does not cache objects close to the S3 lifecycle expiration" {
        val cache = cache()
        cache.remember("old", SHA, storedAt = NOW.minus(Duration.ofDays(29)))
        cache.remember("older", SHA, storedAt = NOW.minus(Duration.ofDays(40)))
        cache.get("old") shouldBe null
        cache.get("older") shouldBe null
    }

    "caches freshly uploaded objects" {
        val cache = cache()
        cache.rememberUploaded("k", SHA)
        cache.get("k") shouldBe SHA
    }

    "entries expire after the ttl" {
        val ticker = FakeTicker()
        val cache = cache(ticker)
        cache.rememberUploaded("k", SHA)

        ticker.advance(Duration.ofMinutes(4))
        cache.get("k") shouldBe SHA

        ticker.advance(Duration.ofMinutes(2))
        cache.get("k") shouldBe null
    }

    "forget drops the entry" {
        val cache = cache()
        cache.rememberUploaded("k", SHA)
        cache.forget("k")
        cache.get("k") shouldBe null
    }
})

class EffectiveConfigurationResolverCacheTest : StringSpec({

    val source = Configuration(
        uid = UUID.fromString("00000000-0000-0000-0000-0000000000c1"),
        version = intArrayOf(1, 0, 0, 0),
        appName = "test-app",
        type = ConfigurationType.DEFAULT,
        configName = "test-config",
        s3key = "configurations/test-app/1.0.0.0/default/test-config",
        mimeType = "application/json",
        contentSha256 = "d".repeat(64),
    )

    fun resolverWith(storage: StorageService, ticker: Ticker = FakeTicker()) =
        EffectiveConfigurationResolver(storage, JsonConfigurationContentValidator(), cache(ticker))

    "a HEAD hit is cached so the next resolve skips S3" {
        val storage = mockk<StorageService>()
        coEvery { storage.headObject(any()) } returns StoredObjectHead(mapOf("content-sha256" to SHA), NOW)
        val resolver = resolverWith(storage)

        resolver.resolve("test-app", "test-config", listOf(source)).checksum shouldBe SHA
        resolver.resolve("test-app", "test-config", listOf(source)).checksum shouldBe SHA

        coVerify(exactly = 1) { storage.headObject(any()) }
        coVerify(exactly = 0) { storage.uploadBytes(any(), any(), any(), any()) }
    }

    "a freshly merged object is cached so the next resolve skips S3" {
        val storage = mockk<StorageService>()
        coEvery { storage.headObject(any()) } returns null
        coEvery { storage.getObjectInputStream(any()) } answers { ByteArrayInputStream("""{"a":1}""".toByteArray()) }
        coEvery { storage.uploadBytes(any(), any(), any(), any()) } returns Unit
        val resolver = resolverWith(storage)

        val first = resolver.resolve("test-app", "test-config", listOf(source))
        val second = resolver.resolve("test-app", "test-config", listOf(source))

        second.checksum shouldBe first.checksum
        second.objectKey shouldBe first.objectKey
        coVerify(exactly = 1) { storage.headObject(any()) }
        coVerify(exactly = 1) { storage.uploadBytes(any(), any(), any(), any()) }
    }

    "an object near lifecycle expiration is checked with HEAD every time" {
        val storage = mockk<StorageService>()
        coEvery { storage.headObject(any()) } returns
            StoredObjectHead(mapOf("content-sha256" to SHA), NOW.minus(Duration.ofDays(29)))
        val resolver = resolverWith(storage)

        resolver.resolve("test-app", "test-config", listOf(source))
        resolver.resolve("test-app", "test-config", listOf(source))

        coVerify(exactly = 2) { storage.headObject(any()) }
    }

    "a HEAD without checksum metadata falls back to merging and is not cached as a hit" {
        val storage = mockk<StorageService>()
        coEvery { storage.headObject(any()) } returns StoredObjectHead(emptyMap(), NOW)
        coEvery { storage.getObjectInputStream(any()) } answers { ByteArrayInputStream("""{"a":1}""".toByteArray()) }
        coEvery { storage.uploadBytes(any(), any(), any(), any()) } returns Unit
        val resolver = resolverWith(storage)

        resolver.resolve("test-app", "test-config", listOf(source))

        coVerify(exactly = 1) { storage.uploadBytes(any(), any(), any(), any()) }
    }

    "forgetting a merged object makes the next resolve check S3 again" {
        val storage = mockk<StorageService>()
        coEvery { storage.headObject(any()) } returns StoredObjectHead(mapOf("content-sha256" to SHA), NOW)
        val resolver = resolverWith(storage)

        val resolved = resolver.resolve("test-app", "test-config", listOf(source))
        resolver.forgetMergedObject(resolved.objectKey)
        resolver.resolve("test-app", "test-config", listOf(source))

        coVerify(exactly = 2) { storage.headObject(any()) }
    }

    "after the ttl the next resolve checks S3 again" {
        val storage = mockk<StorageService>()
        coEvery { storage.headObject(any()) } returns StoredObjectHead(mapOf("content-sha256" to SHA), NOW)
        val ticker = FakeTicker()
        val resolver = resolverWith(storage, ticker)

        resolver.resolve("test-app", "test-config", listOf(source))
        ticker.advance(Duration.ofMinutes(6))
        resolver.resolve("test-app", "test-config", listOf(source))

        coVerify(exactly = 2) { storage.headObject(any()) }
    }

    "an S3 failure on HEAD propagates and caches nothing" {
        val storage = mockk<StorageService>()
        coEvery { storage.headObject(any()) } throws IllegalStateException("s3 down") andThen
            StoredObjectHead(mapOf("content-sha256" to SHA), NOW)
        val resolver = resolverWith(storage)

        shouldThrow<IllegalStateException> { resolver.resolve("test-app", "test-config", listOf(source)) }
        resolver.resolve("test-app", "test-config", listOf(source)).checksum shouldBe SHA

        coVerify(exactly = 2) { storage.headObject(any()) }
    }

    "different source sets do not share a cache entry" {
        val storage = mockk<StorageService>()
        coEvery { storage.headObject(any()) } returns StoredObjectHead(mapOf("content-sha256" to SHA), NOW)
        val resolver = resolverWith(storage)
        val updatedSource = source.copy(contentSha256 = "e".repeat(64))

        val first = resolver.resolve("test-app", "test-config", listOf(source))
        val second = resolver.resolve("test-app", "test-config", listOf(updatedSource))

        (first.objectKey == second.objectKey) shouldBe false
        coVerify(exactly = 2) { storage.headObject(any()) }
    }
})
