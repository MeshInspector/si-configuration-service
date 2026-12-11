package io.smileinspector.configservice.exception

import io.micronaut.http.HttpStatus

class ConfigurationAlreadyExistsException(message: String, cause: Throwable? = null) :
    ConfigurationServiceException(HttpStatus.CONFLICT, message, cause)
