package io.smileinspector.configservice.client

import io.micronaut.http.HttpHeaders
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Header
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.client.annotation.Client
import io.micronaut.retry.annotation.Retryable
import io.smileinspector.configservice.client.dto.AccountUidsRequestDto
import io.smileinspector.configservice.client.dto.AccountUidsResponseDto
import io.smileinspector.configservice.client.dto.PermissionsResponseDto
import io.smileinspector.configservice.client.dto.SubAccountsResponseDto
import io.smileinspector.configservice.client.dto.UserResponseDto
import io.smileinspector.configservice.client.dto.UserUidsRequestDto
import io.smileinspector.configservice.client.dto.UserUidsResponseDto
import java.util.UUID

@Client(id = "users-api")
@Retryable(attempts = "3", delay = "100ms")
interface UsersApiClient {
    @Get(value = "/v1/users/current/permissions")
    suspend fun fetchPermissions(@Header(HttpHeaders.AUTHORIZATION) bearer: String): PermissionsResponseDto

    @Get("/v1/users/{uid}")
    suspend fun fetchUser(@PathVariable uid: UUID): UserResponseDto

    @Post("/v1/users/by-uids")
    suspend fun getUsersByUids(@Body request: UserUidsRequestDto): UserUidsResponseDto

    @Post("/v1/accounts/by-uids")
    suspend fun getAccountsByUids(@Body request: AccountUidsRequestDto): AccountUidsResponseDto

    @Get("/v1/accounts/current/sub-accounts")
    suspend fun getCurrentAccountSubAccounts(@QueryValue size: Int): SubAccountsResponseDto
}
