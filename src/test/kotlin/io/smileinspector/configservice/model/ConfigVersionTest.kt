package io.smileinspector.configservice.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class ConfigVersionTest : StringSpec({
    "should parse canonical version" {
        ConfigVersion.parse("1.2.3.4") shouldBe ConfigVersion(1, 2, 3, 4)
    }

    "should parse v prefixed version" {
        ConfigVersion.parse("v1.2.3.4") shouldBe ConfigVersion(1, 2, 3, 4)
        ConfigVersion.parse("V1.2.3.4") shouldBe ConfigVersion(1, 2, 3, 4)
    }

    "should normalize leading zeros to canonical string" {
        ConfigVersion.parse("v001.002.003.0004").toString() shouldBe "1.2.3.4"
    }

    "should reject non numeric version parts" {
        shouldThrow<IllegalArgumentException> {
            ConfigVersion.parse("1.2.a.4")
        }
    }

    "should reject negative numbers" {
        shouldThrow<IllegalArgumentException> {
            ConfigVersion.parse("1.-2.3.4")
        }
    }

    "should round-trip through the storage representation" {
        val version = ConfigVersion.parse("1.2.3.4")
        ConfigVersion.fromIntArray(version.toIntArray()) shouldBe version
    }

    "storage representation compares numerically, not lexicographically" {
        val lower = ConfigVersion.parse("1.2.0.0").toIntArray().toList()
        val higher = ConfigVersion.parse("1.10.0.0").toIntArray().toList()

        compareParts(lower, higher) shouldBe -1
        compareParts(higher, lower) shouldBe 1
        compareParts(lower, lower) shouldBe 0
    }

    "should reject a storage value that is not four parts" {
        shouldThrow<IllegalArgumentException> { ConfigVersion.fromIntArray(intArrayOf(1, 2, 3)) }
        shouldThrow<IllegalArgumentException> { ConfigVersion.fromIntArray(intArrayOf(1, 2, 3, 4, 5)) }
    }

    "should reject versions with incorrect part count" {
        shouldThrow<IllegalArgumentException> {
            ConfigVersion.parse("1.2.3")
        }
        shouldThrow<IllegalArgumentException> {
            ConfigVersion.parse("1.2.3.4.5")
        }
    }
})

private fun compareParts(a: List<Int>, b: List<Int>): Int =
    a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x.compareTo(y) } ?: 0
