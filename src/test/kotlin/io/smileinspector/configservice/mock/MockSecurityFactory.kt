package io.smileinspector.configservice.mock

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.micronaut.security.authentication.Authentication
import io.micronaut.security.utils.SecurityService
import io.mockk.every
import io.mockk.mockk
import io.smileinspector.configservice.auth.permission.Permission
import jakarta.inject.Singleton
import java.util.*

@Factory
class MockSecurityFactory {

    @Singleton
    @Replaces(SecurityService::class)
    fun mockSecurityService(): SecurityService {
        val auth = mockk<Authentication> {
            every { name } returns "test-user"
            every { attributes } returns mapOf(
                "userUid" to UUID.fromString("00000000-0000-0000-0000-000000000001"),
                "accountUid" to UUID.fromString("00000000-0000-0000-0000-000000000002"),
            )
            every { roles } returns setOf(Permission.ROOT_ADMIN)
        }

        return mockk<SecurityService> {
            every { authentication } returns Optional.of(auth)
        }
    }
}
