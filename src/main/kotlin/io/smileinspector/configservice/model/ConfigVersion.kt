package io.smileinspector.configservice.model

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable

@Serdeable
@Introspected
data class ConfigVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val build: Int,
) {
    init {
        require(major >= 0) { "major must be non-negative" }
        require(minor >= 0) { "minor must be non-negative" }
        require(patch >= 0) { "patch must be non-negative" }
        require(build >= 0) { "build must be non-negative" }
    }

    override fun toString(): String = "$major.$minor.$patch.$build"

    fun toIntArray(): IntArray = intArrayOf(major, minor, patch, build)

    companion object {
        fun fromIntArray(value: IntArray): ConfigVersion {
            require(value.size == 4) { "Stored version must have 4 parts, got ${value.size}" }
            return ConfigVersion(value[0], value[1], value[2], value[3])
        }

        fun parseMin(raw: String): ConfigVersion = parsePartial(raw, fillWith = 0)

        fun parseMax(raw: String): ConfigVersion = parsePartial(raw, fillWith = Int.MAX_VALUE)

        private fun parsePartial(raw: String, fillWith: Int): ConfigVersion {
            val normalized = raw.trim().removePrefix("v").removePrefix("V")
            val parts = normalized.split(".")
            require(parts.size in 1..4) {
                "Invalid version format: '$raw'. Expected 1-4 parts: major[.minor[.patch[.build]]]"
            }
            val numbers = parts.map {
                require(it.isNotBlank()) { "Invalid version format: '$raw'. Empty version part is not allowed." }
                it.toIntOrNull() ?: throw IllegalArgumentException(
                    "Invalid version format: '$raw'. Version parts must be integers."
                )
            }
            return ConfigVersion(
                major = numbers.getOrNull(0) ?: fillWith,
                minor = numbers.getOrNull(1) ?: fillWith,
                patch = numbers.getOrNull(2) ?: fillWith,
                build = numbers.getOrNull(3) ?: fillWith,
            )
        }

        fun parse(raw: String): ConfigVersion {
            val normalized = raw.trim().removePrefix("v").removePrefix("V")
            val parts = normalized.split(".")
            require(parts.size == 4) {
                "Invalid version format: '$raw'. Expected format: major.minor.patch.build"
            }
            val numbers = parts.map {
                require(it.isNotBlank()) {
                    "Invalid version format: '$raw'. Empty version part is not allowed."
                }
                it.toIntOrNull() ?: throw IllegalArgumentException(
                    "Invalid version format: '$raw'. Version parts must be integers."
                )
            }
            return ConfigVersion(
                major = numbers[0],
                minor = numbers[1],
                patch = numbers[2],
                build = numbers[3]
            )
        }
    }
}
