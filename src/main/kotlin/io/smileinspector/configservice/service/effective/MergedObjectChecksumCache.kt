package io.smileinspector.configservice.service.effective

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Ticker
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.Clock
import java.time.Duration
import java.time.Instant

private const val MAX_ENTRIES = 10_000L
private val ENTRY_TTL: Duration = Duration.ofMinutes(5)

// S3 lifecycle rule "effective-configurations-expiration" (terraform-s3-files/envs/*/main.tf) deletes merged
// objects 30 days after upload. Objects close to that age are not cached so a hit never outlives its object.
private val MAX_CACHEABLE_OBJECT_AGE: Duration = Duration.ofDays(29)

@Singleton
class MergedObjectChecksumCache internal constructor(
    private val clock: Clock,
    ticker: Ticker,
) {
    @Inject
    constructor() : this(Clock.systemUTC(), Ticker.systemTicker())

    private val checksums: Cache<String, String> = Caffeine.newBuilder()
        .maximumSize(MAX_ENTRIES)
        .expireAfterWrite(ENTRY_TTL)
        .ticker(ticker)
        .build()

    fun get(objectKey: String): String? = checksums.getIfPresent(objectKey)

    fun remember(objectKey: String, checksum: String, storedAt: Instant) {
        if (Duration.between(storedAt, clock.instant()) < MAX_CACHEABLE_OBJECT_AGE) {
            checksums.put(objectKey, checksum)
        }
    }

    fun rememberUploaded(objectKey: String, checksum: String) = remember(objectKey, checksum, clock.instant())

    fun forget(objectKey: String) = checksums.invalidate(objectKey)
}
