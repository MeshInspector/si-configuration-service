package io.smileinspector.configservice.exception

import io.micronaut.http.HttpStatus

abstract class ConfigurationServiceException(
    val status: HttpStatus,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
