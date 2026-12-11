package io.smileinspector.configservice.exception

import io.micronaut.http.HttpStatus

class ConfigurationSetAlreadyExistsException(message: String) :
    ConfigurationServiceException(HttpStatus.CONFLICT, message)
