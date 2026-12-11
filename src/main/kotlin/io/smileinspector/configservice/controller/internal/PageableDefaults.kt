package io.smileinspector.configservice.controller.internal

import io.micronaut.data.model.Pageable
import io.micronaut.data.model.PersistentEntity
import io.micronaut.data.model.Sort
import io.smileinspector.configservice.entity.EffectiveConfiguration
import kotlin.reflect.KClass

private const val TIEBREAKER = "uid"

private fun Pageable.withDefaultSort(property: String, entityClass: KClass<*>): Pageable {
    val entity = PersistentEntity.of(entityClass.java)
    sort.orderBy.forEach {
        require(entity.getPropertyPath(it.property) != null) { "Cannot sort by unknown field: ${it.property}" }
    }
    val orders = sort.orderBy.ifEmpty { listOf(Sort.Order.desc(property)) }
    if (orders.any { it.property == TIEBREAKER }) return Pageable.from(number, size, Sort.of(orders))
    return Pageable.from(number, size, Sort.of(orders + Sort.Order.desc(TIEBREAKER)))
}

fun withDefaultModifiedAtDesc(pageable: Pageable, entityClass: KClass<*>): Pageable =
    pageable.withDefaultSort("modifiedAt", entityClass)

fun withDefaultRequestedMaxVersionDesc(pageable: Pageable): Pageable =
    pageable.withDefaultSort("requestedMaxVersion", EffectiveConfiguration::class)
