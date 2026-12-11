package io.smileinspector.configservice.controller.internal

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationSet

class PageableDefaultsTest : StringSpec({

    fun ordersOf(pageable: Pageable) = pageable.sort.orderBy.map { "${it.property} ${it.direction}" }

    "applies the default sort when the caller asked for none" {
        ordersOf(withDefaultModifiedAtDesc(Pageable.from(0, 20), Configuration::class)) shouldBe listOf("modifiedAt DESC", "uid DESC")
    }

    "keeps the caller's sort and appends a unique tiebreaker" {
        val requested = Pageable.from(0, 20, Sort.of(Sort.Order.desc("version")))

        ordersOf(withDefaultModifiedAtDesc(requested, Configuration::class)) shouldBe listOf("version DESC", "uid DESC")
    }

    "leaves a sort that already ends on a unique key alone" {
        val requested = Pageable.from(0, 20, Sort.of(Sort.Order.asc("appName"), Sort.Order.asc("uid")))

        ordersOf(withDefaultModifiedAtDesc(requested, Configuration::class)) shouldBe listOf("appName ASC", "uid ASC")
    }

    "effective listings get the same treatment" {
        ordersOf(withDefaultRequestedMaxVersionDesc(Pageable.from(0, 20))) shouldBe
            listOf("requestedMaxVersion DESC", "uid DESC")

        val requested = Pageable.from(0, 20, Sort.of(Sort.Order.asc("strategy")))
        ordersOf(withDefaultRequestedMaxVersionDesc(requested)) shouldBe listOf("strategy ASC", "uid DESC")
    }

    "rejects a sort on a field the entity does not have" {
        val requested = Pageable.from(0, 20, Sort.of(Sort.Order.desc("updatedAt")))

        shouldThrow<IllegalArgumentException> { withDefaultModifiedAtDesc(requested, ConfigurationSet::class) }
            .message shouldBe "Cannot sort by unknown field: updatedAt"
    }

    "preserves page number and size" {
        val paged = withDefaultModifiedAtDesc(Pageable.from(3, 45), Configuration::class)

        paged.number shouldBe 3
        paged.size shouldBe 45
    }
})
