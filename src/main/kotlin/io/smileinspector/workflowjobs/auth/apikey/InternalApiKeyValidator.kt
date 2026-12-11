package io.smileinspector.workflowjobs.auth.apikey

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Property
import io.micronaut.scheduling.annotation.Scheduled
import io.smileinspector.workflowjobs.exception.InternalApiKeyUnavailableException
import io.smileinspector.workflowjobs.exception.InvalidApiKeyException
import jakarta.inject.Singleton
import software.amazon.awssdk.services.ssm.SsmAsyncClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private val logger = KotlinLogging.logger {}

const val INTERNAL_API_KEY_HEADER = "X-Authorization"

private const val SSM_READ_TIMEOUT_SECONDS = 10L

// verify must not be suspend: Micronaut throws an NPE in a suspending @RequestFilter.
@Singleton
open class InternalApiKeyValidator(
    private val ssmAsyncClient: SsmAsyncClient,
    @param:Property(name = "internal-api.key-parameter-name") private val parameterName: String
) {

    private val cachedKey = AtomicReference<ByteArray>()

    @Scheduled(initialDelay = "0s", fixedDelay = "\${internal-api.key-cache-ttl-seconds:300}s")
    open fun refresh() {
        val request = GetParameterRequest.builder()
            .name(parameterName)
            .withDecryption(true)
            .build()

        runCatching {
            ssmAsyncClient.getParameter(request)
                .get(SSM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .parameter()
                .value()
                .toByteArray(StandardCharsets.UTF_8)
        }.onSuccess { value ->
            if (cachedKey.getAndSet(value) == null) {
                logger.info { "Loaded the internal API key from '$parameterName'" }
            }
        }.onFailure { exception ->
            if (cachedKey.get() == null) {
                logger.error(exception) { "Cannot read the internal API key '$parameterName'" }
            } else {
                logger.warn(exception) { "Internal API key refresh failed, keeping the loaded copy" }
            }
        }
    }

    open fun verify(presentedKey: String?) {
        if (presentedKey.isNullOrBlank()) {
            throw InvalidApiKeyException("Missing $INTERNAL_API_KEY_HEADER header")
        }

        val expected = cachedKey.get()
            ?: throw InternalApiKeyUnavailableException("Internal API key '$parameterName' is not loaded")

        val presented = presentedKey.toByteArray(StandardCharsets.UTF_8)

        if (!MessageDigest.isEqual(expected, presented)) {
            logger.warn { "Rejected internal call with an invalid $INTERNAL_API_KEY_HEADER" }
            throw InvalidApiKeyException("Invalid $INTERNAL_API_KEY_HEADER header")
        }
    }
}
