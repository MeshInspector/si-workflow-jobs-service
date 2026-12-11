package io.smileinspector.workflowjobs.client

import io.micronaut.http.HttpHeaders
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Header
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.ReadTimeoutException
import io.micronaut.http.client.exceptions.ResponseClosedException
import io.micronaut.retry.annotation.Retryable
import io.smileinspector.workflowjobs.client.dto.PermissionsResponseDto

@Client(id = "users-api")
@Retryable(
    attempts = "3",
    delay = "100ms",
    includes = [ResponseClosedException::class, ReadTimeoutException::class]
)
interface UsersApiClient {

    @Get("/v1/users/current/permissions")
    suspend fun fetchPermissions(@Header(HttpHeaders.AUTHORIZATION) bearer: String): PermissionsResponseDto
}
