package io.smileinspector.configservice.storage

import io.github.oshai.kotlinlogging.KotlinLogging
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.client.AccountRegionsApiClient
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private val logger = KotlinLogging.logger {}

private val MIRRORS_TTL: Duration = Duration.ofMinutes(5)

@Singleton
open class AccountMirrors(
    private val accountRegionsApiClient: AccountRegionsApiClient,
    private val userSecurityContext: UserSecurityContext,
) {
    private val mirroredRegionsByAccountUid = ConcurrentHashMap<UUID, LoadedMirrors>()

    open suspend fun mirroredUrl(presignedUrl: URL, bucket: String, region: String): String {
        val url = presignedUrl.toExternalForm()
        val domain = currentMirroredRegions()[region] ?: return url
        return "https://$bucket-s3.$domain" + url.removePrefix("${presignedUrl.protocol}://${presignedUrl.authority}")
    }

    private suspend fun currentMirroredRegions(): Map<String, String> {
        val accountUid = userSecurityContext.findAccountUid() ?: return emptyMap()
        val now = Instant.now()
        mirroredRegionsByAccountUid[accountUid]?.takeIf { it.loadedAt.plus(MIRRORS_TTL).isAfter(now) }
            ?.let { return it.mirroredRegions }
        val mirroredRegions = try {
            accountRegionsApiClient.getCurrentAccountRegions().mirroredRegions
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "Failed to load the mirrored regions of account $accountUid" }
            return emptyMap()
        }
        mirroredRegionsByAccountUid[accountUid] = LoadedMirrors(mirroredRegions, now)
        return mirroredRegions
    }

    private data class LoadedMirrors(val mirroredRegions: Map<String, String>, val loadedAt: Instant)
}
