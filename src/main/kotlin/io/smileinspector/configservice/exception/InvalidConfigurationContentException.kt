package io.smileinspector.configservice.exception

import io.micronaut.http.HttpStatus

class InvalidConfigurationContentException(message: String, cause: Throwable? = null) :
    ConfigurationServiceException(HttpStatus.UNPROCESSABLE_ENTITY, message, cause)
