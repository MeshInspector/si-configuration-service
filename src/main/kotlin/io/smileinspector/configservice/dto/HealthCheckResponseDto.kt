package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable
import java.time.Instant

@Serdeable
data class HealthCheckResponseDto(
    val status: String = "UP",
    val message: String = "OK",
    val timestamp: String = Instant.now().toString(),
    val application: String = "configuration-service",
    val serviceVersion: String,
    val instanceKey: String,
) {

    companion object {

        fun up(serviceVersion: String, instanceKey: String): HealthCheckResponseDto =
            HealthCheckResponseDto(
                status = "UP",
                message = "OK",
                timestamp = Instant.now().toString(),
                application = "configuration-service",
                serviceVersion = serviceVersion,
                instanceKey = instanceKey,
            )

        fun down(serviceVersion: String, instanceKey: String, message: String): HealthCheckResponseDto =
            HealthCheckResponseDto(
                status = "DOWN",
                message = message,
                timestamp = Instant.now().toString(),
                application = "configuration-service",
                serviceVersion = serviceVersion,
                instanceKey = instanceKey
            )
    }
}

