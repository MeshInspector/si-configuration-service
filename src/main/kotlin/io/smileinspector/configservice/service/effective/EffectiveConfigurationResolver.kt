package io.smileinspector.configservice.service.effective

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.MapperFeature
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.service.StorageService
import io.smileinspector.configservice.service.validation.JsonConfigurationContentValidator
import io.smileinspector.configservice.util.buildEffectiveConfigurationObjectKey
import io.smileinspector.configservice.util.sha256Hex
import io.smileinspector.configservice.util.withIoAndMdc
import jakarta.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private const val JSON_MIME_TYPE = "application/json"
private const val MAX_MERGE_DEPTH = 10
private const val CONTENT_SHA256_METADATA = "content-sha256"

// Persisted in effective_configurations.strategy and filtered on by the portal. Do not rename.
private const val JSON_MERGE_STRATEGY = "json-merge"
private const val DIRECT_STRATEGY = "direct-override"
private const val STRATEGY_VERSION = 1

@Singleton
class EffectiveConfigurationResolver(
    private val storageService: StorageService,
    private val jsonValidator: JsonConfigurationContentValidator,
    private val checksumCache: MergedObjectChecksumCache = MergedObjectChecksumCache(),
) {

    private val canonicalObjectMapper: JsonMapper = JsonMapper.builder()
        .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .build()

    /** [sources] is ordered low-to-high priority: default, account, user. */
    suspend fun resolve(
        appName: String,
        configName: String,
        sources: List<Configuration>,
    ): ResolvedEffectiveConfiguration {
        require(sources.isNotEmpty()) { "resolve requires at least one source" }
        return if (sources.all { jsonValidator.supports(it.mimeType) }) mergeJson(appName, configName, sources)
        else directOverride(appName, configName, sources.last())
    }

    private fun directOverride(
        appName: String,
        configName: String,
        source: Configuration,
    ): ResolvedEffectiveConfiguration = ResolvedEffectiveConfiguration(
        appName = appName,
        configName = configName,
        type = source.type.value,
        version = source.versionString,
        mimeType = source.mimeType,
        strategy = DIRECT_STRATEGY,
        strategyVersion = STRATEGY_VERSION,
        objectKey = source.s3key,
        checksum = source.contentSha256,
        sources = listOf(source),
    )

    private suspend fun mergeJson(
        appName: String,
        configName: String,
        sources: List<Configuration>,
    ): ResolvedEffectiveConfiguration {
        val mergeInputHash = buildMergeInputHash(appName, configName, sources)
        val objectKey = buildEffectiveConfigurationObjectKey(
            strategy = JSON_MERGE_STRATEGY,
            strategyVersion = STRATEGY_VERSION,
            appName = appName,
            configName = configName,
            mergeInputHash = mergeInputHash
        )

        val checksum = checksumCache.get(objectKey)
            ?: storedChecksum(objectKey)
            ?: mergeAndUpload(objectKey, mergeInputHash, sources)

        return ResolvedEffectiveConfiguration(
            appName = appName,
            configName = configName,
            type = "${sources.last().type.value}/merged",
            version = "${sources.last().versionString}/merged",
            mimeType = JSON_MIME_TYPE,
            strategy = JSON_MERGE_STRATEGY,
            strategyVersion = STRATEGY_VERSION,
            objectKey = objectKey,
            checksum = checksum,
            sources = sources
        )
    }

    fun forgetMergedObject(objectKey: String) = checksumCache.forget(objectKey)

    private suspend fun storedChecksum(objectKey: String): String? {
        val head = storageService.headObject(objectKey) ?: return null
        val checksum = head.metadata[CONTENT_SHA256_METADATA] ?: return null
        checksumCache.remember(objectKey, checksum, head.lastModified)
        return checksum
    }

    private suspend fun mergeAndUpload(
        objectKey: String,
        mergeInputHash: String,
        sources: List<Configuration>,
    ): String {
        val mergedBytes = mergeSources(sources)
        val contentSha256 = mergedBytes.sha256Hex()

        storageService.uploadBytes(
            s3key = objectKey,
            bytes = mergedBytes,
            contentType = JSON_MIME_TYPE,
            metadata = mapOf(
                CONTENT_SHA256_METADATA to contentSha256,
                "strategy" to JSON_MERGE_STRATEGY,
                "strategy-version" to STRATEGY_VERSION.toString(),
                "merge-input-hash" to mergeInputHash,
            )
        )
        checksumCache.rememberUploaded(objectKey, contentSha256)
        return contentSha256
    }

    private suspend fun mergeSources(sources: List<Configuration>): ByteArray {
        val parsedSources = coroutineScope {
            sources.map { source -> async { parseSourceJson(source) } }.awaitAll()
        }
        val mergedNode = parsedSources.reduce { base, next -> mergeNodes(base, next, currentDepth = 0) }
        return canonicalObjectMapper.writeValueAsBytes(mergedNode)
    }

    private suspend fun parseSourceJson(source: Configuration): JsonNode {
        return withIoAndMdc {
            storageService.getObjectInputStream(source.s3key).use { inputStream ->
                runCatching { jsonValidator.readTree(inputStream) }
                    .getOrElse {
                        throw IllegalStateException("Stored JSON configuration ${source.uid} contains invalid JSON content", it)
                    }
            }
        }
    }

    private fun mergeNodes(baseNode: JsonNode, overridingNode: JsonNode, currentDepth: Int): JsonNode {
        if (baseNode.isObject && overridingNode.isObject) {
            if (currentDepth > MAX_MERGE_DEPTH) {
                return overridingNode.deepCopy()
            }

            val merged = baseNode.deepCopy<JsonNode>() as ObjectNode
            overridingNode.properties().forEach { (fieldName, overrideValue) ->
                val baseValue = merged.get(fieldName)
                val mergedValue = if (baseValue != null && baseValue.isObject && overrideValue.isObject) {
                    mergeNodes(baseValue, overrideValue, currentDepth + 1)
                } else {
                    overrideValue.deepCopy()
                }
                merged.set<JsonNode>(fieldName, mergedValue)
            }
            return merged
        }

        return overridingNode.deepCopy()
    }

    private fun buildMergeInputHash(
        appName: String,
        configName: String,
        sources: List<Configuration>,
    ): String {
        val mergeInputHashInput = EffectiveConfigurationMergeInputHashInput(
            strategy = JSON_MERGE_STRATEGY,
            strategyVersion = STRATEGY_VERSION,
            appName = appName,
            configName = configName,
            mimeType = JSON_MIME_TYPE,
            sources = sources.map(::toMergeInputHashSource)
        )

        return canonicalObjectMapper.writeValueAsBytes(mergeInputHashInput).sha256Hex()
    }

    private fun toMergeInputHashSource(source: Configuration): EffectiveConfigurationMergeInputHashSource {
        return EffectiveConfigurationMergeInputHashSource(
            type = source.type.value,
            uid = source.uid.toString(),
            accountUid = source.accountUid?.toString(),
            userUid = source.userUid?.toString(),
            version = source.versionString,
            s3key = source.s3key,
            mimeType = source.mimeType,
            contentSha256 = source.contentSha256,
        )
    }

}

private data class EffectiveConfigurationMergeInputHashInput(
    val strategy: String,
    val strategyVersion: Int,
    val appName: String,
    val configName: String,
    val mimeType: String,
    val sources: List<EffectiveConfigurationMergeInputHashSource>,
)

private data class EffectiveConfigurationMergeInputHashSource(
    val type: String,
    val uid: String,
    val accountUid: String?,
    val userUid: String?,
    val version: String,
    val s3key: String,
    val mimeType: String,
    val contentSha256: String,
)
