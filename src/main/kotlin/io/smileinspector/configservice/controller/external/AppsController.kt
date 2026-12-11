package io.smileinspector.configservice.controller.external

import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.micronaut.security.rules.SecurityRule
import io.smileinspector.configservice.auth.annotation.PermissionsAllowed
import io.smileinspector.configservice.dto.AppResponseDto
import io.smileinspector.configservice.service.AppService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag

@Controller("/v1/apps")
@Tag(name = "Apps")
@OpenAPIGroup("public", "private")
open class AppsController(
    private val service: AppService,
) {

    @Get
    @PermissionsAllowed(SecurityRule.IS_AUTHENTICATED)
    @Operation(
        summary = "List apps with their latest released version",
        description = "Tells you which version of each app is live right now, so a configuration or a " +
            "preset can be created against it without looking the number up by hand. Versions use the " +
            "same major.minor.patch.build format as configurations, and an app shows up here as soon as " +
            "its first release reports a version."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun listApps(): List<AppResponseDto> = service.list()
}
