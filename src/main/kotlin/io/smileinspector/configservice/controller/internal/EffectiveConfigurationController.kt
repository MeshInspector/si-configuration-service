package io.smileinspector.configservice.controller.internal

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Delete
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.smileinspector.configservice.auth.annotation.PermissionsAllowed
import io.smileinspector.configservice.auth.permission.Permission
import io.smileinspector.configservice.dto.DeleteResponseDto
import io.smileinspector.configservice.service.effective.EffectiveConfigurationService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.constraints.NotBlank

private val logger = KotlinLogging.logger {}

@Controller("/v1/configurations/effective")
@Tag(name = "Effective Configurations")
@OpenAPIGroup("private")
open class EffectiveConfigurationController(
    private val service: EffectiveConfigurationService
) {

    @Delete("/{appName}/{configName}")
    @PermissionsAllowed(Permission.ROOT_ADMIN)
    @Operation(
        summary = "Delete configurations up to max version",
        description = "Delete configurations up to max version"
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun delete(
        @PathVariable @NotBlank appName: String,
        @PathVariable @NotBlank configName: String,
        @QueryValue @NotBlank maxVersion: String
    ): DeleteResponseDto {
        logger.info { "Deleting effective configurations: $appName, $configName, $maxVersion" }

        return service.effectiveDelete(appName, configName, maxVersion)
    }
}
