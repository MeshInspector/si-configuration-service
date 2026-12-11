package io.smileinspector.configservice.repository

import io.micronaut.data.annotation.Query
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.kotlin.CoroutinePageableCrudRepository
import io.smileinspector.configservice.entity.Configuration
import io.smileinspector.configservice.entity.ConfigurationType
import java.util.UUID

private const val ALIAS = "configuration_"

private const val LIST_WHERE = """
    WHERE (:type IS NULL OR $ALIAS.type = :type)
      AND (CAST(:accountUids AS UUID[]) IS NULL OR $ALIAS.account_uid = ANY(CAST(:accountUids AS UUID[])))
      AND (:userUid IS NULL OR $ALIAS.user_uid = :userUid)
      AND (CAST(:versionMin AS INTEGER[]) IS NULL OR $ALIAS.version >= :versionMin)
      AND (CAST(:versionMax AS INTEGER[]) IS NULL OR $ALIAS.version <= :versionMax)
      AND (
        :searchTerm IS NULL
        OR $ALIAS.app_name ILIKE '%' || :searchTerm || '%'
        OR $ALIAS.config_name ILIKE '%' || :searchTerm || '%'
        OR $ALIAS.mime_type ILIKE '%' || :searchTerm || '%'
      )
"""

@JdbcRepository(dialect = Dialect.POSTGRES)
interface ConfigurationRepository : CoroutinePageableCrudRepository<Configuration, Long> {
    @Query("SELECT 1")
    suspend fun ping(): Int

    @Query(
        """
        SELECT * FROM configurations
        WHERE app_name = :appName
          AND config_name = :configName
          AND type = :type
          AND version = :version
          AND (:accountUid IS NULL OR account_uid = :accountUid)
          AND (:userUid IS NULL OR user_uid = :userUid)
        LIMIT 1
        """
    )
    suspend fun findExactByProps(
        appName: String,
        configName: String,
        type: ConfigurationType,
        accountUid: UUID?,
        userUid: UUID?,
        version: IntArray,
    ): Configuration?

    @Query(
        """
        SELECT * FROM configurations
        WHERE app_name = :appName
          AND config_name = :configName
          AND type = :type
          AND version <= :maxVersion
          AND (:accountUid IS NULL OR account_uid = :accountUid)
          AND (:userUid IS NULL OR user_uid = :userUid)
        ORDER BY version DESC
        LIMIT 1
        """
    )
    suspend fun findBestVersion(
        appName: String,
        configName: String,
        type: ConfigurationType,
        maxVersion: IntArray,
        accountUid: UUID? = null,
        userUid: UUID? = null,
    ): Configuration?

    @Query(
        """
        SELECT * FROM configurations
        WHERE app_name = :appName
          AND config_name = :configName
          AND type = :type
          AND version <= :maxVersion
          AND (:accountUid IS NULL OR account_uid = :accountUid)
          AND (:userUid IS NULL OR user_uid = :userUid)
          AND configuration_set_uid IS NULL
        ORDER BY version DESC
        """
    )
    suspend fun findUpToVersionByProps(
        appName: String,
        configName: String,
        type: ConfigurationType,
        accountUid: UUID?,
        userUid: UUID?,
        maxVersion: IntArray,
    ): List<Configuration>

    suspend fun findByUid(uid: UUID): Configuration?

    suspend fun findByUidIn(uids: Collection<UUID>): List<Configuration>

    suspend fun findByConfigurationSetUid(configurationSetUid: UUID): List<Configuration>

    @Query(
        value = "SELECT ${ALIAS}.* FROM configurations $ALIAS $LIST_WHERE",
        countQuery = "SELECT COUNT(1) FROM configurations $ALIAS $LIST_WHERE",
    )
    suspend fun findAllWithFilters(
        type: String?,
        accountUids: Array<String>?,
        userUid: UUID?,
        versionMin: IntArray?,
        versionMax: IntArray?,
        searchTerm: String?,
        pageable: Pageable,
    ): Page<Configuration>
}
