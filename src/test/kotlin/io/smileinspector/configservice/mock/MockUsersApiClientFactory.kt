package io.smileinspector.configservice.mock

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.mockk.coEvery
import io.mockk.mockk
import io.smileinspector.configservice.client.UsersApiClient
import io.smileinspector.configservice.client.dto.AccountResponseDto
import io.smileinspector.configservice.client.dto.AccountUidsRequestDto
import io.smileinspector.configservice.client.dto.AccountUidsResponseDto
import io.smileinspector.configservice.client.dto.UserResponseDto
import io.smileinspector.configservice.client.dto.UserUidsRequestDto
import io.smileinspector.configservice.client.dto.UserUidsResponseDto
import jakarta.inject.Singleton
import java.util.UUID

@Factory
class MockUsersApiClientFactory {

    companion object {
        /**
         * The raw mock. Injecting UsersApiClient gives the @Retryable proxy wrapping it, which
         * MockK refuses to clear or verify, so tests that count calls reach for this instead.
         */
        lateinit var mock: UsersApiClient
            private set
    }

    @Singleton
    @Replaces(UsersApiClient::class)
    fun mockUsersApiClient(): UsersApiClient {
        val testAccountUid = UUID.fromString("00000000-0000-0000-0000-000000000002")

        fun user(uid: UUID) = UserResponseDto(
            firstName = "Test",
            lastName = "User",
            email = "test@test.com",
            accountUid = testAccountUid,
            accountName = "Test Account",
            username = "testuser",
            uid = uid,
        )

        mock = mockk<UsersApiClient> {
            coEvery { fetchUser(any()) } answers { user(firstArg<UUID>()) }
            coEvery { getUsersByUids(any()) } answers {
                UserUidsResponseDto(firstArg<UserUidsRequestDto>().uids.map(::user))
            }
            coEvery { getAccountsByUids(any()) } answers {
                AccountUidsResponseDto(
                    firstArg<AccountUidsRequestDto>().uids.map { AccountResponseDto(it, "Account $it") },
                )
            }
        }
        return mock
    }
}
