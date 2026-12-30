package io.smileinspector.configservice.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.json.JsonMapper
import io.smileinspector.configservice.auth.context.UserSecurityContext
import io.smileinspector.configservice.dto.InstallerSyncResponseDto
import io.smileinspector.configservice.dto.InstallerVersionListResponseDto
import io.smileinspector.configservice.dto.RejectedInstallerDto
import io.smileinspector.configservice.exception.InstallersNotConfiguredException
import io.smileinspector.configservice.model.ConfigVersion
import io.smileinspector.configservice.model.InstallerManifest
import io.smileinspector.configservice.model.InstallerStatus
import io.smileinspector.configservice.model.InstallerVersion
import io.smileinspector.configservice.repository.InstallerVersionRepository
import io.smileinspector.configservice.storage.InstallerStorage
import jakarta.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

private val logger = KotlinLogging.logger {}

private const val MANIFEST_SCHEMA_VERSION = 1
private const val PARALLEL_READS = 10

@Singleton
class InstallerVersionService(
    private val storage: InstallerStorage,
    private val repository: InstallerVersionRepository,
    private val jsonMapper: JsonMapper,
    private val userSecurityContext: UserSecurityContext,
) {

    suspend fun list(limit: Int, cursor: String?): InstallerVersionListResponseDto {
        requireAvailable()
        return InstallerVersionListResponseDto.from(repository.findPage(limit, cursor))
    }

    /**
     * Brings the table in line with the bucket. Every version is saved on its own, so a call that was cut short is
     * finished by the next one. Which version is active is not decided here.
     */
    suspend fun sync(): InstallerSyncResponseDto {
        requireAvailable()
        // one for the whole sync, taken before it goes parallel
        val actor = userSecurityContext.getCurrentUserEmail()
        val startedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS)

        // the table before the bucket: a version another call saves in between must not look gone from S3
        val ready = repository.listStates().filter { it.status == InstallerStatus.READY }
        val tags = storage.listReleaseTags().toSet()

        val readyTags = ready.mapTo(mutableSetOf()) { it.tag }
        val outcomes = inParallel(tags.filter { it !in readyTags }) { importRelease(it, actor, startedAt) }
        val expired = inParallel(ready.filter { it.tag !in tags }) { state ->
            state.version.takeIf { repository.markExpired(it, actor, startedAt) }
        }.filterNotNull()

        val result = InstallerSyncResponseDto(
            added = outcomes.filterIsInstance<Outcome.Added>().map { it.version },
            expired = expired,
            pendingTags = outcomes.filterIsInstance<Outcome.Pending>().map { it.tag },
            rejected = outcomes.filterIsInstance<Outcome.Rejected>().map { RejectedInstallerDto(it.tag, it.reason) },
        )
        result.rejected.forEach { logger.warn { "Installers of ${it.tag} are rejected: ${it.reason}" } }
        logger.info {
            "Synced installers: added=${result.added} expired=${result.expired} " +
                "pending=${result.pendingTags} rejected=${result.rejected.size}"
        }
        return result
    }

    private suspend fun importRelease(tag: String, actor: String, startedAt: Instant): Outcome {
        val content = storage.readManifest(tag) ?: return Outcome.Pending(tag)
        val version = try {
            readVersion(tag, content, actor, startedAt)
        } catch (e: InvalidManifestException) {
            return Outcome.Rejected(tag, e.message)
        }
        return if (repository.saveReady(version)) Outcome.Added(version.version) else Outcome.AlreadySaved
    }

    private suspend fun readVersion(
        tag: String,
        content: ByteArray,
        actor: String,
        startedAt: Instant,
    ): InstallerVersion {
        val manifest = try {
            jsonMapper.readValue(content, InstallerManifest::class.java)
        } catch (e: IOException) {
            logger.debug(e) { "Cannot read the manifest of $tag" }
            null
        } ?: throw InvalidManifestException("the manifest cannot be read")

        check(manifest.schemaVersion == MANIFEST_SCHEMA_VERSION) { "unknown schema version ${manifest.schemaVersion}" }
        check(manifest.tag == tag) { "the manifest is of the tag '${manifest.tag}'" }
        check(isVersionOfTag(manifest.version, tag)) { "the version '${manifest.version}' does not match the tag" }
        check(manifest.files.isNotEmpty()) { "it has no files" }
        manifest.files.forEach { file ->
            // links to these keys are given out later: nothing outside the release may get in
            check(file.key.startsWith(storage.releasePrefix(tag))) { "${file.name} is outside the release" }
            val size = storage.sizeOf(file.key)
            check(size != null) { "${file.name} is not in the bucket" }
            check(size == file.size) { "${file.name} has $size bytes, the manifest says ${file.size}" }
        }

        return InstallerVersion(
            version = manifest.version,
            tag = tag,
            status = InstallerStatus.READY,
            publishedAt = parseInstant(manifest.publishedAt),
            commit = manifest.commit,
            files = manifest.files,
            createdBy = actor,
            createdAt = startedAt,
            updatedBy = actor,
            updatedAt = startedAt,
        )
    }

    /** a tag is `v1.2.3.4` with the environment after a dash, production has none */
    private fun isVersionOfTag(version: String, tag: String): Boolean =
        runCatching { ConfigVersion.parse(version).toString() }.getOrNull() == version &&
            tag.substringBefore('-') == "v$version"

    private fun parseInstant(value: String): Instant =
        try {
            Instant.parse(value)
        } catch (_: DateTimeParseException) {
            throw InvalidManifestException("publishedAt '$value' is not a time")
        }

    private fun requireAvailable() {
        if (!storage.isConfigured || !repository.isConfigured) throw InstallersNotConfiguredException()
    }

    private inline fun check(condition: Boolean, reason: () -> String) {
        if (!condition) throw InvalidManifestException(reason())
    }

    private suspend fun <T, R> inParallel(items: List<T>, action: suspend (T) -> R): List<R> = coroutineScope {
        val permits = Semaphore(PARALLEL_READS)
        items.map { async { permits.withPermit { action(it) } } }.awaitAll()
    }

    private sealed interface Outcome {
        data class Added(val version: String) : Outcome
        data object AlreadySaved : Outcome
        data class Pending(val tag: String) : Outcome
        data class Rejected(val tag: String, val reason: String) : Outcome
    }

    private class InvalidManifestException(override val message: String) : RuntimeException(message)
}
