package io.smileinspector.configservice.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.http.HttpStatus
import io.smileinspector.configservice.dto.BulkConfigurationItemDto
import io.smileinspector.configservice.dto.BulkConfigurationKind
import io.smileinspector.configservice.dto.BulkConfigurationResultDto
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.exception.ConfigurationNotFoundException
import io.smileinspector.configservice.exception.ConfigurationServiceException
import io.smileinspector.configservice.model.ConfigVersion
import io.smileinspector.configservice.service.effective.EffectiveConfigurationService
import io.smileinspector.configservice.service.effective.EffectiveTarget
import io.smileinspector.configservice.util.withIoAndMdc
import jakarta.inject.Singleton
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll

private val logger = KotlinLogging.logger {}

@Singleton
open class BulkConfigurationService(
    private val configurationService: ConfigurationService,
    private val effectiveService: EffectiveConfigurationService,
) {

    open suspend fun get(items: List<BulkConfigurationItemDto>): List<BulkConfigurationResultDto> = withIoAndMdc {
        val targets = items
            .filter { it.type == BulkConfigurationKind.EFFECTIVE }
            .map { it.userUid }
            .distinct()
            .associateWith { userUid -> async { catching { effectiveService.resolveTarget(userUid) } } }

        val exactUids = items.filter { it.type == BulkConfigurationKind.EXACT }.mapNotNull { it.uid }.toSet()
        val exactEntities = async { catching { configurationService.findAllByUids(exactUids) } }

        items.map { item ->
            async {
                try {
                    when (item.type) {
                        BulkConfigurationKind.EFFECTIVE -> getEffective(item, targets.getValue(item.userUid))
                        BulkConfigurationKind.EXACT -> getExact(item, exactEntities)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure(item, e)
                }
            }
        }.awaitAll()
    }

    private suspend fun getEffective(
        item: BulkConfigurationItemDto,
        target: Deferred<Result<EffectiveTarget>>,
    ): BulkConfigurationResultDto {
        val appName = requireField(item.appName, "appName")
        val configName = requireField(item.configName, "configName")
        val version = ConfigVersion.parse(requireField(item.maxVersion, "maxVersion"))
        val effective = effectiveService.getEffective(appName, configName, version, target.await().getOrThrow())
        return BulkConfigurationResultDto(request = item, status = HttpStatus.OK.code, effective = effective)
    }

    private suspend fun getExact(
        item: BulkConfigurationItemDto,
        entities: Deferred<Result<Map<UUID, Configuration>>>,
    ): BulkConfigurationResultDto {
        val uid = requireNotNull(item.uid) { "uid is required for type '${item.type.value}'" }
        val entity = entities.await().getOrThrow()[uid]
            ?: throw ConfigurationNotFoundException("Configuration not found: uid=$uid")
        val configuration = configurationService.toReadableResponse(entity)
        return BulkConfigurationResultDto(request = item, status = HttpStatus.OK.code, configuration = configuration)
    }

    private fun requireField(value: String?, name: String): String {
        require(!value.isNullOrBlank()) { "$name is required for type '${BulkConfigurationKind.EFFECTIVE.value}'" }
        return value
    }

    private fun failure(item: BulkConfigurationItemDto, e: Exception): BulkConfigurationResultDto {
        val (status, message) = when (e) {
            is ConfigurationServiceException -> e.status to e.message
            is IllegalArgumentException -> HttpStatus.BAD_REQUEST to (e.message ?: "Invalid request parameters")
            else -> {
                logger.error(e) { "Bulk item failed: $item" }
                HttpStatus.INTERNAL_SERVER_ERROR to "An unexpected error occurred"
            }
        }
        if (status.code < 500) logger.warn { "Bulk item ${item.type.value} failed with ${status.code}: $message" }
        return BulkConfigurationResultDto(request = item, status = status.code, error = message ?: status.reason)
    }

    private suspend fun <T> catching(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
}
