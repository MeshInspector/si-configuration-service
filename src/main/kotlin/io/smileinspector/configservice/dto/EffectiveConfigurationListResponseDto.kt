package io.smileinspector.configservice.dto

import io.micronaut.data.model.Page
import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class EffectiveConfigurationListResponseDto(
    val items: List<EffectiveConfigurationResponse>,
    val totalCount: Long,
    val totalPages: Int,
    val pageNumber: Int,
    val hasNext: Boolean,
    val hasPrev: Boolean,
) {
    companion object {
        fun from(page: Page<EffectiveConfigurationResponse>): EffectiveConfigurationListResponseDto =
            EffectiveConfigurationListResponseDto(
                items = page.content,
                totalCount = page.totalSize,
                totalPages = page.totalPages,
                pageNumber = page.pageNumber,
                hasNext = page.hasNext(),
                hasPrev = page.hasPrevious(),
            )
    }
}
