package io.smileinspector.configservice.service.effective

import java.util.UUID

data class EffectiveConfigurationListFilters(
    val appName: String? = null,
    val configName: String? = null,
    val strategy: String? = null,
    val userUid: UUID? = null,
    val accountUid: UUID? = null,
    /** Matches any of the three scope slots (default/account/user source). */
    val sourceUid: UUID? = null,
    val requestedMaxVersionMin: String? = null,
    val requestedMaxVersionMax: String? = null,
    val searchTerm: String? = null,
)
