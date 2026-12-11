package io.smileinspector.configservice.repository

import io.micronaut.data.annotation.Query
import io.micronaut.data.jdbc.annotation.JdbcRepository
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.query.builder.sql.Dialect
import io.micronaut.data.repository.kotlin.CoroutinePageableCrudRepository
import io.smileinspector.configservice.entity.EffectiveConfiguration
import java.util.UUID

private const val ALIAS = "effective_configuration_"

private const val LIST_WHERE = """
    WHERE (:strategy IS NULL OR $ALIAS.strategy = :strategy)
      AND (:appName IS NULL OR $ALIAS.app_name = :appName)
      AND (:configName IS NULL OR $ALIAS.config_name = :configName)
      AND (:sourceUid IS NULL OR :sourceUid IN (
        $ALIAS.default_source_uid,
        $ALIAS.account_source_uid,
        $ALIAS.user_source_uid
      ))
      AND (:userUid IS NULL OR EXISTS (
        SELECT 1 FROM configurations c
        WHERE c.uid = $ALIAS.user_source_uid
          AND c.user_uid = :userUid
      ))
      AND (CAST(:accountUids AS UUID[]) IS NULL OR EXISTS (
        SELECT 1 FROM configurations c
        WHERE c.uid IN (
          $ALIAS.account_source_uid,
          $ALIAS.user_source_uid
        )
          AND c.account_uid = ANY(CAST(:accountUids AS UUID[]))
      ))
      AND (CAST(:requestedMin AS INTEGER[]) IS NULL
        OR $ALIAS.requested_max_version >= :requestedMin)
      AND (CAST(:requestedMax AS INTEGER[]) IS NULL
        OR $ALIAS.requested_max_version <= :requestedMax)
      AND (
        :searchTerm IS NULL
        OR $ALIAS.app_name ILIKE '%' || :searchTerm || '%'
        OR $ALIAS.config_name ILIKE '%' || :searchTerm || '%'
      )
"""

@JdbcRepository(dialect = Dialect.POSTGRES)
interface EffectiveConfigurationRepository : CoroutinePageableCrudRepository<EffectiveConfiguration, Long> {

    suspend fun findByUid(uid: UUID): EffectiveConfiguration?

    @Query(
        """
        INSERT INTO effective_configurations (
            strategy, strategy_version, app_name, config_name, object_key,
            mime_type, content_sha256,
            resolved_version, requested_max_version,
            default_source_uid, account_source_uid, user_source_uid
        )
        SELECT
            :strategy, :strategyVersion, :appName, :configName, :objectKey,
            :mimeType, :contentSha256,
            CAST(:resolvedVersion AS INTEGER[]), CAST(:requestedMaxVersion AS INTEGER[]),
            CAST(:defaultSourceUid AS UUID), CAST(:accountSourceUid AS UUID), CAST(:userSourceUid AS UUID)
        WHERE NOT EXISTS (
            SELECT 1 FROM effective_configurations existing
            WHERE existing.strategy = :strategy
              AND existing.strategy_version = :strategyVersion
              AND existing.app_name = :appName
              AND existing.config_name = :configName
              AND existing.object_key = :objectKey
              AND existing.requested_max_version >= CAST(:requestedMaxVersion AS INTEGER[])
        )
        ON CONFLICT ON CONSTRAINT uq_effective_configurations_key DO UPDATE SET
            modified_at           = CURRENT_TIMESTAMP,
            content_sha256        = EXCLUDED.content_sha256,
            requested_max_version = EXCLUDED.requested_max_version
        WHERE effective_configurations.requested_max_version < EXCLUDED.requested_max_version
        """
    )
    suspend fun upsertByKey(
        strategy: String,
        strategyVersion: Int,
        appName: String,
        configName: String,
        objectKey: String,
        mimeType: String,
        contentSha256: String,
        requestedMaxVersion: IntArray,
        resolvedVersion: IntArray,
        defaultSourceUid: UUID?,
        accountSourceUid: UUID?,
        userSourceUid: UUID?,
    ): Int

    @Query(
        value = "SELECT ${ALIAS}.* FROM effective_configurations $ALIAS $LIST_WHERE",
        countQuery = "SELECT COUNT(1) FROM effective_configurations $ALIAS $LIST_WHERE",
    )
    suspend fun findAllWithFilters(
        strategy: String?,
        appName: String?,
        configName: String?,
        userUid: UUID?,
        accountUids: Array<String>?,
        sourceUid: UUID?,
        requestedMin: IntArray?,
        requestedMax: IntArray?,
        searchTerm: String?,
        pageable: Pageable,
    ): Page<EffectiveConfiguration>

    @Query(
        """
        SELECT * FROM effective_configurations
        WHERE default_source_uid IN (:sourceUids)
           OR account_source_uid IN (:sourceUids)
           OR user_source_uid IN (:sourceUids)
        """
    )
    suspend fun findAllBySourceUids(sourceUids: Collection<UUID>): List<EffectiveConfiguration>

    /**
     * NOTE: callers must guard against an empty collection — PG rejects `IN ()` as syntax error.
     * Prefer [EffectiveConfigurationService.deleteBySourceUids] which provides the guard.
     */
    @Query(
        """
        DELETE FROM effective_configurations
        WHERE default_source_uid IN (:sourceUids)
           OR account_source_uid IN (:sourceUids)
           OR user_source_uid IN (:sourceUids)
        """
    )
    suspend fun deleteAllBySourceUids(sourceUids: Collection<UUID>): Int
}
