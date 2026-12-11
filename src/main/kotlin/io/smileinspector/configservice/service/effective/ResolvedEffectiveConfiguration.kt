package io.smileinspector.configservice.service.effective

import io.smileinspector.configservice.entity.Configuration

data class ResolvedEffectiveConfiguration(
    val appName: String,
    val configName: String,
    val type: String,
    val version: String,
    val mimeType: String,
    val strategy: String,
    val strategyVersion: Int,
    val objectKey: String,
    val checksum: String,
    val sources: List<Configuration>,
)
