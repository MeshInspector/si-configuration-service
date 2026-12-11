package io.smileinspector.configservice.dto

import io.micronaut.data.model.Page
import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class ConfigurationListResponseDto(
    val items: List<ConfigurationResponseDto>,
    val totalCount: Long,
    val totalPages: Int,
    val pageNumber: Int,
    val hasNext: Boolean,
    val hasPrev: Boolean,
) {
    companion object {
        fun from(page: Page<ConfigurationResponseDto>): ConfigurationListResponseDto = ConfigurationListResponseDto(
            items = page.content,
            totalCount = page.totalSize,
            totalPages = page.totalPages,
            pageNumber = page.pageNumber,
            hasNext = page.hasNext(),
            hasPrev = page.hasPrevious(),
        )
    }
}
