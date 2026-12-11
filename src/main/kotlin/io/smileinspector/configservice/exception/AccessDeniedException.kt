package io.smileinspector.configservice.exception

import io.micronaut.http.HttpStatus

class AccessDeniedException(message: String) :
    ConfigurationServiceException(HttpStatus.FORBIDDEN, message)
