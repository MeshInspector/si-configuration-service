package io.smileinspector.configservice.repository

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.micronaut.context.env.Environment
import io.micronaut.data.model.Pageable
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.configservice.entity.ConfigurationSet
import io.smileinspector.configservice.entity.ConfigurationType
import io.smileinspector.configservice.postgres.PostgresTestContainer
import java.util.UUID

@MicronautTest(transactional = false, environments = [Environment.TEST])
class ConfigurationSetRepositoryTest(
    private val repository: ConfigurationSetRepository,
) : StringSpec() {

    companion object {
        private val postgresContainer = PostgresTestContainer()

        init {
            postgresContainer.start()
        }
    }

    init {
        "round-trips the array columns and filters by scope and name" {
            repository.deleteAll()
            val accountUid = UUID.randomUUID()
            val actor = UUID.randomUUID()
            repository.save(
                ConfigurationSet(
                    name = "Miller Aligner",
                    version = intArrayOf(1, 0, 0, 0),
                    type = ConfigurationType.ACCOUNT,
                    accountUid = accountUid,
                    appNames = arrayOf("Application", "Doctor viewer"),
                    createdByUid = actor,
                    modifiedByUid = actor,
                )
            )
            repository.save(
                ConfigurationSet(
                    name = "Other",
                    version = intArrayOf(2, 0, 0, 0),
                    type = ConfigurationType.DEFAULT,
                    appNames = arrayOf("Application"),
                    createdByUid = actor,
                    modifiedByUid = actor,
                )
            )

            val scoped = repository.findAllWithFilters(
                type = "ACCOUNT",
                accountUids = arrayOf(accountUid.toString()),
                userUid = null,
                versionMin = null,
                versionMax = null,
                searchTerm = null,
                pageable = Pageable.from(0, 10),
            )

            scoped.totalSize shouldBe 1
            val stored = scoped.content.single()
            stored.name shouldBe "Miller Aligner"
            stored.version.toList() shouldBe listOf(1, 0, 0, 0)
            stored.versionString shouldBe "1.0.0.0"
            stored.appNames.toList() shouldBe listOf("Application", "Doctor viewer")

            repository.findAllWithFilters(
                type = null, accountUids = null, userUid = null,
                versionMin = null, versionMax = null, searchTerm = "aligner",
                pageable = Pageable.from(0, 10),
            ).totalSize shouldBe 1
            repository.findAllWithFilters(
                type = null, accountUids = null, userUid = null,
                versionMin = null, versionMax = null, searchTerm = null,
                pageable = Pageable.from(0, 10),
            ).totalSize shouldBe 2
        }

        "finds a set already covering any of the given apps in the same scope and version" {
            repository.deleteAll()
            val accountUid = UUID.randomUUID()
            val actor = UUID.randomUUID()
            val existing = repository.save(
                ConfigurationSet(
                    name = "Brand A",
                    version = intArrayOf(1, 0, 0, 0),
                    type = ConfigurationType.ACCOUNT,
                    accountUid = accountUid,
                    appNames = arrayOf("SmileInspector"),
                    createdByUid = actor,
                    modifiedByUid = actor,
                )
            )

            suspend fun findFor(
                apps: Array<String>,
                type: ConfigurationType = ConfigurationType.ACCOUNT,
                version: IntArray = intArrayOf(1, 0, 0, 0),
                inAccountUid: UUID? = accountUid,
                userUid: UUID? = null,
                excludedUid: UUID? = null,
            ) = repository.findTargetingAnyApp(type, version, inAccountUid, userUid, apps, excludedUid)

            findFor(arrayOf("SmileInspector"))?.name shouldBe "Brand A"
            findFor(arrayOf("DoctorViewer", "SmileInspector"))?.name shouldBe "Brand A"

            findFor(arrayOf("DoctorViewer")) shouldBe null
            findFor(arrayOf("SmileInspector"), excludedUid = existing.uid) shouldBe null
            findFor(arrayOf("SmileInspector"), version = intArrayOf(2, 0, 0, 0)) shouldBe null
            findFor(arrayOf("SmileInspector"), type = ConfigurationType.DEFAULT, inAccountUid = null) shouldBe null
            findFor(arrayOf("SmileInspector"), inAccountUid = UUID.randomUUID()) shouldBe null
            findFor(arrayOf("SmileInspector"), type = ConfigurationType.USER, userUid = UUID.randomUUID()) shouldBe null
        }

        "two sets share a scope and version while covering different apps" {
            repository.deleteAll()
            val accountUid = UUID.randomUUID()
            val actor = UUID.randomUUID()
            listOf("SmileInspector" to "For SI", "DoctorViewer" to "For Viewer").forEach { (app, name) ->
                repository.save(
                    ConfigurationSet(
                        name = name,
                        version = intArrayOf(1, 0, 0, 0),
                        type = ConfigurationType.ACCOUNT,
                        accountUid = accountUid,
                        appNames = arrayOf(app),
                        createdByUid = actor,
                        modifiedByUid = actor,
                    )
                )
            }

            repository.findTargetingAnyApp(
                type = ConfigurationType.ACCOUNT,
                version = intArrayOf(1, 0, 0, 0),
                accountUid = accountUid,
                userUid = null,
                appNames = arrayOf("SmileInspector", "DoctorViewer"),
                excludedUid = null,
            ) shouldNotBe null
        }

        "filters by several accounts at once" {
            repository.deleteAll()
            val parentAccountUid = UUID.randomUUID()
            val subAccountUid = UUID.randomUUID()
            val otherAccountUid = UUID.randomUUID()
            val actor = UUID.randomUUID()
            listOf(parentAccountUid, subAccountUid, otherAccountUid).forEachIndexed { index, accountUid ->
                repository.save(
                    ConfigurationSet(
                        name = "Preset $index",
                        version = intArrayOf(1, 0, 0, index),
                        type = ConfigurationType.ACCOUNT,
                        accountUid = accountUid,
                        appNames = arrayOf("Application"),
                        createdByUid = actor,
                        modifiedByUid = actor,
                    )
                )
            }

            val reachable = repository.findAllWithFilters(
                type = null, accountUids = arrayOf("$parentAccountUid", "$subAccountUid"), userUid = null,
                versionMin = null, versionMax = null, searchTerm = null,
                pageable = Pageable.from(0, 10),
            )

            reachable.totalSize shouldBe 2
            reachable.content.map { it.accountUid }.toSet() shouldBe setOf(parentAccountUid, subAccountUid)
        }
    }
}
