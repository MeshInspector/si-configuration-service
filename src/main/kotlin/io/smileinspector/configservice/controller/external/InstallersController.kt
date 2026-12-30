package io.smileinspector.configservice.controller.external

import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.Status
import io.micronaut.openapi.annotation.OpenAPIGroup
import io.smileinspector.configservice.auth.annotation.PermissionsAllowed
import io.smileinspector.configservice.auth.permission.Permission
import io.smileinspector.configservice.dto.InstallerSyncResponseDto
import io.smileinspector.configservice.dto.InstallerVersionListResponseDto
import io.smileinspector.configservice.service.InstallerVersionService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag

private const val MAX_PAGE_SIZE = 100

@Controller("/v1/installers")
@Tag(name = "Installers")
@OpenAPIGroup("private")
open class InstallersController(
    private val service: InstallerVersionService,
) {

    @Get
    @PermissionsAllowed(Permission.ROOT_ADMIN)
    @Operation(
        summary = "List the known versions of the desktop installers",
        description = "Newest first, as of the last sync. `limit` is 1 to $MAX_PAGE_SIZE; pass `nextCursor` of a " +
            "page as `cursor` to get the next one. The files of an EXPIRED version are no longer in storage."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun list(
        @QueryValue(defaultValue = "20") limit: Int,
        @QueryValue cursor: String?,
    ): InstallerVersionListResponseDto {
        require(limit in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        return service.list(limit, cursor)
    }

    @Post("/sync")
    @PermissionsAllowed(Permission.ROOT_ADMIN)
    @Operation(
        summary = "Get the installer versions from storage",
        description = "Adds the versions published since the last sync and marks those whose files are gone as " +
            "EXPIRED. Safe to repeat. Does not change which version is active."
    )
    @Produces(MediaType.APPLICATION_JSON)
    @Status(HttpStatus.OK)
    open suspend fun sync(): InstallerSyncResponseDto = service.sync()
}
