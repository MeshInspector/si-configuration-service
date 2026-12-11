package io.smileinspector.configservice.controller.external

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.data.model.Pageable
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.smileinspector.configservice.auth.annotation.PermissionsAllowed
import io.smileinspector.configservice.auth.permission.Permission
import io.smileinspector.configservice.dto.EffectiveConfigurationListResponseDto
import io.smileinspector.configservice.service.effective.EffectiveConfigurationListFilters
import io.smileinspector.configservice.service.effective.EffectiveConfigurationService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import java.util.UUID

private val logger = KotlinLogging.logger {}

@Controller("/v1/configurations/effective")
@Tag(name = "Effective Configurations")
@OpenAPIGroup("public", "private")
open class EffectiveConfigurationListController(
    private val effectiveConfigurationService: EffectiveConfigurationService,
) {

    @Get
    @PermissionsAllowed(Permission.ROOT_ADMIN, Permission.ACCOUNT_ADMIN)
    @Operation(
        summary = "List effective configurations with filters & pagination",
        description = "ROOT_ADMIN sees all rows; ACCOUNT_ADMIN is scoped to their own account."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun list(
        @QueryValue appName: String?,
        @QueryValue configName: String?,
        @QueryValue strategy: String?,
        @QueryValue userUid: UUID?,
        @QueryValue accountUid: UUID?,
        @QueryValue sourceUid: UUID?,
        @QueryValue requestedMaxVersionMin: String?,
        @QueryValue requestedMaxVersionMax: String?,
        @QueryValue searchTerm: String?,
        pageable: Pageable,
    ): EffectiveConfigurationListResponseDto {
        val filters = EffectiveConfigurationListFilters(
            appName = appName,
            configName = configName,
            strategy = strategy,
            userUid = userUid,
            accountUid = accountUid,
            sourceUid = sourceUid,
            requestedMaxVersionMin = requestedMaxVersionMin,
            requestedMaxVersionMax = requestedMaxVersionMax,
            searchTerm = searchTerm,
        )
        logger.info { "Listing effective configurations: $filters" }
        return effectiveConfigurationService.list(filters, pageable)
    }
}
