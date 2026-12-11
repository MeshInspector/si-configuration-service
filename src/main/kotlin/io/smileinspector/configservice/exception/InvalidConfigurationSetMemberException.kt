package io.smileinspector.configservice.exception

import io.micronaut.http.HttpStatus

class InvalidConfigurationSetMemberException(message: String) :
    ConfigurationServiceException(HttpStatus.UNPROCESSABLE_ENTITY, message)
