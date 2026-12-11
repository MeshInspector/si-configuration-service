package io.smileinspector.configservice.controller

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.smileinspector.configservice.exception.AccessDeniedException
import io.smileinspector.configservice.exception.ConfigurationAlreadyExistsException
import io.smileinspector.configservice.exception.ConfigurationNotFoundException
import io.smileinspector.configservice.exception.ConfigurationServiceException
import io.smileinspector.configservice.exception.InvalidConfigurationContentException
import io.smileinspector.configservice.exception.InvalidUploadTokenException
import io.smileinspector.configservice.exception.UploadNotCompletedException

// The controller tests cover @Error dispatch end to end (404, 409, 422) but never reach 403.
class GlobalExceptionHandlerTest : StringSpec({
    val handler = GlobalExceptionHandler()
    val request = HttpRequest.GET<Any>("/v1/configurations")

    listOf<Pair<ConfigurationServiceException, HttpStatus>>(
        AccessDeniedException("Insufficient permissions to read") to HttpStatus.FORBIDDEN,
        ConfigurationNotFoundException("Configuration not found") to HttpStatus.NOT_FOUND,
        ConfigurationAlreadyExistsException("Configuration already exists") to HttpStatus.CONFLICT,
        InvalidConfigurationContentException("Invalid content") to HttpStatus.UNPROCESSABLE_ENTITY,
        UploadNotCompletedException("Upload not completed") to HttpStatus.UNPROCESSABLE_ENTITY,
        InvalidUploadTokenException("Malformed upload token") to HttpStatus.BAD_REQUEST,
    ).forEach { (exception, expectedStatus) ->
        "${exception::class.simpleName} maps to ${expectedStatus.code}" {
            val response = handler.handleConfigurationService(request, exception)

            response.status shouldBe expectedStatus
            response.body()!!.status shouldBe expectedStatus.code
            response.body()!!.error shouldBe expectedStatus.reason
            response.body()!!.message shouldBe exception.message
            response.body()!!.path shouldBe "/v1/configurations"
        }
    }
})
