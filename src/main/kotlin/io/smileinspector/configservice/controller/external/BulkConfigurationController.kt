package io.smileinspector.configservice.controller.external

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Consumes
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.micronaut.security.rules.SecurityRule
import io.smileinspector.configservice.auth.annotation.PermissionsAllowed
import io.smileinspector.configservice.dto.BulkConfigurationItemDto
import io.smileinspector.configservice.dto.BulkConfigurationKind
import io.smileinspector.configservice.dto.BulkConfigurationRequestDto
import io.smileinspector.configservice.dto.BulkConfigurationResponseDto
import io.smileinspector.configservice.service.BulkConfigurationService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kotlin.time.measureTimedValue

private val logger = KotlinLogging.logger {}

@Controller("/v1/configurations/bulk")
@Tag(name = "Configurations")
@OpenAPIGroup("public", "private")
open class BulkConfigurationController(
    private val service: BulkConfigurationService,
) {

    @Post
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "Fetch several configurations in one request",
        description = "Each item is either `effective` (appName, configName, maxVersion, optional userUid - " +
            "same as GET /v1/configurations/effective/{appName}/{configName}) or `exact` (uid - same as " +
            "GET /v1/configurations/{uid}). Items are resolved in parallel with the same permission checks " +
            "as the single endpoints. Results keep the request order; each carries its own HTTP status, " +
            "so one missing or forbidden item does not fail the others."
    )
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun get(@Body @Valid request: BulkConfigurationRequestDto): BulkConfigurationResponseDto {
        val params = request.items.joinToString(prefix = "[", postfix = "]") { it.describe() }
        logger.info { "bulk-configuration started: ${request.items.size} item(s) $params" }

        val (results, duration) = measureTimedValue { service.get(request.items) }

        logger.info {
            "bulk-configuration finished in ${duration.inWholeMilliseconds} ms: " +
                "statuses=${results.groupingBy { it.status }.eachCount()} $params"
        }
        return BulkConfigurationResponseDto(results)
    }

    private fun BulkConfigurationItemDto.describe(): String = when (type) {
        BulkConfigurationKind.EFFECTIVE ->
            "effective:$appName/$configName@$maxVersion" + (userUid?.let { "?userUid=$it" } ?: "")
        BulkConfigurationKind.EXACT -> "exact:$uid"
    }
}
