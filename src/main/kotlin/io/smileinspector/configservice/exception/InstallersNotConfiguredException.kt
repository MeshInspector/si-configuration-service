package io.smileinspector.configservice.exception

import io.micronaut.http.HttpStatus

class InstallersNotConfiguredException :
    ConfigurationServiceException(HttpStatus.SERVICE_UNAVAILABLE, "Installers are not available in this environment")
