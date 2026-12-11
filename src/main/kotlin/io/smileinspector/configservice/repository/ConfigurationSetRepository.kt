package io.smileinspector.configservice.repository

import io.micronaut.data.annotation.Query
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.kotlin.CoroutinePageableCrudRepository
import io.smileinspector.configservice.entity.ConfigurationSet
import io.smileinspector.configservice.entity.ConfigurationType
import java.util.UUID

private const val ALIAS = "configuration_set_"

private const val LIST_WHERE = """
    WHERE (:type IS NULL OR $ALIAS.type = :type)
      AND (CAST(:accountUids AS UUID[]) IS NULL OR $ALIAS.account_uid = ANY(CAST(:accountUids AS UUID[])))
      AND (:userUid IS NULL OR $ALIAS.user_uid = :userUid)
      AND (CAST(:versionMin AS INTEGER[]) IS NULL OR $ALIAS.version >= :versionMin)
      AND (CAST(:versionMax AS INTEGER[]) IS NULL OR $ALIAS.version <= :versionMax)
      AND (:searchTerm IS NULL OR $ALIAS.name ILIKE '%' || :searchTerm || '%')
"""

@JdbcRepository(dialect = Dialect.POSTGRES)
interface ConfigurationSetRepository : CoroutinePageableCrudRepository<ConfigurationSet, Long> {

    suspend fun findByUid(uid: UUID): ConfigurationSet?

    @Query(
        """
        SELECT * FROM configuration_sets
        WHERE type = :type
          AND version = :version
          AND account_uid IS NOT DISTINCT FROM :accountUid
          AND user_uid IS NOT DISTINCT FROM :userUid
          AND app_names && CAST(:appNames AS TEXT[])
          AND (:excludedUid IS NULL OR uid <> :excludedUid)
        LIMIT 1
        """
    )
    suspend fun findTargetingAnyApp(
        type: ConfigurationType,
        version: IntArray,
        accountUid: UUID?,
        userUid: UUID?,
        appNames: Array<String>,
        excludedUid: UUID?,
    ): ConfigurationSet?

    @Query(
        value = "SELECT ${ALIAS}.* FROM configuration_sets $ALIAS $LIST_WHERE",
        countQuery = "SELECT COUNT(1) FROM configuration_sets $ALIAS $LIST_WHERE",
    )
    suspend fun findAllWithFilters(
        type: String?,
        accountUids: Array<String>?,
        userUid: UUID?,
        versionMin: IntArray?,
        versionMax: IntArray?,
        searchTerm: String?,
        pageable: Pageable,
    ): Page<ConfigurationSet>
}
