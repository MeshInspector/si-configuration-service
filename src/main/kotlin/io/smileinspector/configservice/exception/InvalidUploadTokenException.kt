package io.smileinspector.configservice.exception

import io.micronaut.http.HttpStatus

class InvalidUploadTokenException(message: String, cause: Throwable? = null) :
    ConfigurationServiceException(HttpStatus.BAD_REQUEST, message, cause)
