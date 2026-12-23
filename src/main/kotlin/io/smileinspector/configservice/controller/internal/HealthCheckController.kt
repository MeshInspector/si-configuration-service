package io.smileinspector.configservice.controller.internal

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Value
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Produces
import io.micronaut.security.annotation.Secured
import io.micronaut.security.rules.SecurityRule
import io.smileinspector.configservice.dto.HealthCheckResponseDto
import io.smileinspector.configservice.repository.ConfigurationRepository
import io.smileinspector.configservice.service.StorageService
import io.swagger.v3.oas.annotations.Hidden
import kotlinx.coroutines.CancellationException

const val HEALTH_CHECK_PATH = "/v1/configurations/health"

private val logger = KotlinLogging.logger {}

@Controller
@Secured(SecurityRule.IS_ANONYMOUS)
@Hidden
open class HealthCheckController(
    private val configurationRepository: ConfigurationRepository,
    private val storageService: StorageService,
    @param:Value("\${app.metadata.service-version}") private val serviceVersion: String,
    @param:Value("\${app.metadata.instance-key}") private val instanceKey: String,
) {

    @Get("/status")
    @Produces(MediaType.APPLICATION_JSON)
    open suspend fun status(): HttpResponse<HealthCheckResponseDto> =
        HttpResponse
            .ok(HealthCheckResponseDto.up(serviceVersion, instanceKey))

    @Get(HEALTH_CHECK_PATH)
    @Produces(MediaType.APPLICATION_JSON)
    open suspend fun health(): HttpResponse<HealthCheckResponseDto> =
        try {
            configurationRepository.ping()
            storageService.ping()
            HttpResponse
                .ok(HealthCheckResponseDto.up(serviceVersion, instanceKey))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e) { "Health check failed" }
            HttpResponse
                .status<HealthCheckResponseDto>(HttpStatus.SERVICE_UNAVAILABLE)
                .body(HealthCheckResponseDto.down(serviceVersion, instanceKey, message = "Database or S3 is unavailable"))
        }
}
