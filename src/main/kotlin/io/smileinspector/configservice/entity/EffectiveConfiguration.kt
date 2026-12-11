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

@MappedEntity(value = "effective_configurations")
@Introspected
data class EffectiveConfiguration(
    @field:Id
    @field:GeneratedValue(GeneratedValue.Type.AUTO)
    val id: Long = 0,

    @field:MappedProperty("uid")
    val uid: UUID = UUID.randomUUID(),

    @field:MappedProperty("strategy")
    val strategy: String,

    @field:MappedProperty("strategy_version")
    val strategyVersion: Int,

    @field:MappedProperty("app_name")
    val appName: String,

    @field:MappedProperty("config_name")
    val configName: String,

    @field:MappedProperty("object_key")
    val objectKey: String,

    @field:MappedProperty("mime_type")
    val mimeType: String,

    @field:MappedProperty("content_sha256")
    val contentSha256: String,

    @field:TypeDef(type = DataType.INTEGER_ARRAY)
    @field:MappedProperty("resolved_version")
    val resolvedVersion: IntArray,

    @field:TypeDef(type = DataType.INTEGER_ARRAY)
    @field:MappedProperty("requested_max_version")
    val requestedMaxVersion: IntArray,

    @field:MappedProperty("default_source_uid")
    val defaultSourceUid: UUID? = null,

    @field:MappedProperty("account_source_uid")
    val accountSourceUid: UUID? = null,

    @field:MappedProperty("user_source_uid")
    val userSourceUid: UUID? = null,

    @field:DateCreated
    @field:MappedProperty("created_at")
    val createdAt: Instant = Instant.now(),

    @field:DateUpdated
    @field:MappedProperty("modified_at")
    val modifiedAt: Instant = Instant.now(),
) {
    @get:Transient
    val resolvedConfigVersion: ConfigVersion
        get() = ConfigVersion.fromIntArray(resolvedVersion)

    @get:Transient
    val requestedMaxConfigVersion: ConfigVersion
        get() = ConfigVersion.fromIntArray(requestedMaxVersion)

    @get:Transient
    val sourceUids: List<UUID>
        get() = listOfNotNull(defaultSourceUid, accountSourceUid, userSourceUid)
}
