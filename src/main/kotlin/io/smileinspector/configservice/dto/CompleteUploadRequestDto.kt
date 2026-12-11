package io.smileinspector.configservice.dto

import io.micronaut.serde.annotation.Serdeable
import jakarta.validation.constraints.NotBlank

@Serdeable
data class CompleteUploadRequestDto(
    @field:NotBlank val uploadToken: String,
)
