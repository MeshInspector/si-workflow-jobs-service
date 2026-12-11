package io.smileinspector.workflowjobs.auth.token

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.core.annotation.NonNull
import io.micronaut.core.annotation.Nullable
import io.micronaut.core.order.Ordered
import io.micronaut.http.HttpRequest
import io.micronaut.security.authentication.Authentication
import io.micronaut.security.token.validator.TokenValidator
import io.smileinspector.workflowjobs.auth.context.ACCOUNT_UID_ATTR
import io.smileinspector.workflowjobs.auth.context.USER_UID_ATTR
import io.smileinspector.workflowjobs.client.UsersApiClient
import io.smileinspector.workflowjobs.client.dto.PermissionsResponseDto
import io.smileinspector.workflowjobs.controller.internal.HEALTH_CHECK_PATH
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.reactive.asPublisher
import org.reactivestreams.Publisher

private val logger = KotlinLogging.logger {}

@Singleton
class ExternalPermissionsTokenValidator(
    private val usersApiClient: UsersApiClient
) : TokenValidator<HttpRequest<*>>, Ordered {

    override fun getOrder(): Int = Ordered.HIGHEST_PRECEDENCE

    override fun validateToken(
        token: @NonNull String,
        request: @Nullable HttpRequest<*>
    ): @NonNull Publisher<Authentication> = flow {
        if (request?.path == HEALTH_CHECK_PATH) return@flow
        runCatching { usersApiClient.fetchPermissions("Bearer $token") }
            .onSuccess { emit(buildAuth(it)) }
            .onFailure { logger.error(it) { "ExternalPermissionsTokenValidator => External auth failed" } }
    }.asPublisher()

    private fun buildAuth(response: PermissionsResponseDto): Authentication {
        logger.debug { "Building external permissions token" }
        return Authentication.build(
            response.username,
            response.permissions.map { it.permissionCode },
            mapOf(
                USER_UID_ATTR to response.userUid,
                ACCOUNT_UID_ATTR to response.accountUid
            )
        )
    }
}
