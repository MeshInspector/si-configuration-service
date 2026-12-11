package io.smileinspector.configservice.controller

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.core.convert.exceptions.ConversionErrorException
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Error
import jakarta.validation.ConstraintViolationException
import io.micronaut.http.server.exceptions.NotFoundException
import io.micronaut.security.authentication.AuthorizationException
import io.smileinspector.configservice.dto.ErrorResponseDto
import io.smileinspector.configservice.exception.ConfigurationServiceException

private val logger = KotlinLogging.logger {}

@Controller
open class GlobalExceptionHandler {

    @Error(exception = ConfigurationServiceException::class, global = true)
    fun handleConfigurationService(request: HttpRequest<*>, exception: ConfigurationServiceException) =
        errorResponse(request, exception.status, exception.message, exception)

    @Error(exception = IllegalArgumentException::class, global = true)
    fun handleIllegalArgument(request: HttpRequest<*>, exception: IllegalArgumentException) =
        errorResponse(request, HttpStatus.BAD_REQUEST, exception.message ?: "Invalid request parameters", exception)

    @Error(exception = ConstraintViolationException::class, global = true)
    fun handleConstraintViolation(request: HttpRequest<*>, exception: ConstraintViolationException) =
        errorResponse(
            request,
            HttpStatus.BAD_REQUEST,
            exception.constraintViolations.joinToString("; ") {
                "${it.propertyPath.last()} ${it.message}"
            },
            exception,
        )

    @Error(exception = ConversionErrorException::class, global = true)
    fun handleConversionError(request: HttpRequest<*>, exception: ConversionErrorException) =
        errorResponse(request, HttpStatus.BAD_REQUEST, "Error parsing the request", exception)

    @Error(exception = AuthorizationException::class, global = true)
    fun handleAuthorization(request: HttpRequest<*>, exception: AuthorizationException) =
        errorResponse(request, HttpStatus.UNAUTHORIZED, exception.message ?: "Authorization error", exception)

    @Error(exception = NotFoundException::class, global = true)
    fun handleNotFound(request: HttpRequest<*>, exception: NotFoundException) =
        errorResponse(request, HttpStatus.NOT_FOUND, "Page not found: ${request.path}", exception)

    @Error(exception = RuntimeException::class, global = true)
    fun handleUnexpected(request: HttpRequest<*>, exception: RuntimeException) =
        errorResponse(request, HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", exception)

    private fun errorResponse(
        request: HttpRequest<*>,
        status: HttpStatus,
        message: String?,
        exception: Throwable,
    ): HttpResponse<ErrorResponseDto> {
        if (status.code >= 500) logger.error(exception) { "${request.path}: $message" }
        else logger.warn { "${request.path}: $message" }

        return HttpResponse.status<ErrorResponseDto>(status).body(
            ErrorResponseDto(
                status = status.code,
                error = status.reason,
                message = message ?: status.reason,
                path = request.path,
            )
        )
    }
}
