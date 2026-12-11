package io.smileinspector.configservice.entity

import io.micronaut.core.annotation.Introspected
import io.micronaut.data.annotation.DateCreated
import io.micronaut.data.annotation.DateUpdated
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.MappedProperty
import io.micronaut.data.annotation.Transient
import io.micronaut.data.annotation.TypeDef
import io.micronaut.data.model.DataType
import io.smileinspector.configservice.model.ConfigVersion
import java.time.Instant
import java.util.UUID

@MappedEntity(value = "configuration_sets")
@Introspected
data class ConfigurationSet(
    @field:Id
    @field:GeneratedValue(GeneratedValue.Type.AUTO)
    val id: Long = 0,

    @field:MappedProperty("uid")
    val uid: UUID = UUID.randomUUID(),

    @field:MappedProperty("name")
    val name: String,

    @field:TypeDef(type = DataType.INTEGER_ARRAY)
    @field:MappedProperty("version")
    val version: IntArray,

    @field:TypeDef(type = DataType.STRING)
    @field:MappedProperty("type")
    val type: ConfigurationType,

    @field:MappedProperty("account_uid")
    val accountUid: UUID? = null,

    @field:MappedProperty("user_uid")
    val userUid: UUID? = null,

    @field:TypeDef(type = DataType.STRING_ARRAY)
    @field:MappedProperty("app_names")
    val appNames: Array<String>,

    @field:DateCreated
    @field:MappedProperty("created_at")
    val createdAt: Instant = Instant.now(),

    @field:DateUpdated
    @field:MappedProperty("modified_at")
    val modifiedAt: Instant = Instant.now(),

    @field:MappedProperty("created_by_uid")
    val createdByUid: UUID,

    @field:MappedProperty("modified_by_uid")
    val modifiedByUid: UUID,
) {
    @get:Transient
    val configVersion: ConfigVersion
        get() = ConfigVersion.fromIntArray(version)

    @get:Transient
    val versionString: String
        get() = configVersion.toString()
}
