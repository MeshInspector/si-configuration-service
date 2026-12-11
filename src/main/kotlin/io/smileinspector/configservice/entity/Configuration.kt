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

enum class ConfigurationType(val value: String) {
    USER("user"),
    ACCOUNT("account"),
    DEFAULT("default");
}

@MappedEntity(value = "configurations")
@Introspected
data class Configuration(
    @field:Id
    @field:GeneratedValue(GeneratedValue.Type.AUTO)
    val id: Long = 0,

    @field:MappedProperty("uid")
    val uid: UUID = UUID.randomUUID(),

    @field:TypeDef(type = DataType.INTEGER_ARRAY)
    @field:MappedProperty("version")
    val version: IntArray,

    @field:MappedProperty("app_name")
    val appName: String,

    @field:TypeDef(type = DataType.STRING)
    @field:MappedProperty("type")
    val type: ConfigurationType = ConfigurationType.DEFAULT,

    @field:MappedProperty("account_uid")
    val accountUid: UUID? = null,

    @field:MappedProperty("user_uid")
    val userUid: UUID? = null,

    @field:MappedProperty("configuration_set_uid")
    val configurationSetUid: UUID? = null,

    @field:MappedProperty("config_name")
    val configName: String,

    @field:MappedProperty("s3key")
    val s3key: String,

    @field:MappedProperty("mime_type")
    val mimeType: String,

    @field:MappedProperty("content_sha256")
    var contentSha256: String,

    @field:DateCreated
    @field:MappedProperty("created_at")
    val createdAt: Instant = Instant.now(),

    @field:DateUpdated
    @field:MappedProperty("modified_at")
    val modifiedAt: Instant = Instant.now(),

    @field:MappedProperty("created_by_uid")
    val createdByUid: UUID? = null,

    @field:MappedProperty("modified_by_uid")
    val modifiedByUid: UUID? = null,
) {
    @get:Transient
    val configVersion: ConfigVersion
        get() = ConfigVersion.fromIntArray(version)

    @get:Transient
    val versionString: String
        get() = configVersion.toString()

    companion object {
        fun build(
            appName: String,
            configName: String,
            version: ConfigVersion,
            mimeType: String,
            type: ConfigurationType,
            s3key: String,
            contentSha256: String,
            createdByUid: UUID,
            accountUid: UUID? = null,
            userUid: UUID? = null,
            configurationSetUid: UUID? = null,
        ): Configuration {
            return Configuration(
                uid = UUID.randomUUID(),
                version = version.toIntArray(),
                appName = appName,
                type = type,
                accountUid = accountUid,
                userUid = userUid,
                configurationSetUid = configurationSetUid,
                configName = configName,
                s3key = s3key,
                mimeType = mimeType,
                contentSha256 = contentSha256,
                createdByUid = createdByUid,
                modifiedByUid = createdByUid,
            )
        }
    }
}
