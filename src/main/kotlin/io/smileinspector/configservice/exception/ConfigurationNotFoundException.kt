package io.smileinspector.configservice.exception

import io.micronaut.http.HttpStatus

class ConfigurationNotFoundException(message: String) :
    ConfigurationServiceException(HttpStatus.NOT_FOUND, message)
