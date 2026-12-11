package io.smileinspector.workflowjobs.config

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.future.await
import software.amazon.awssdk.services.ssm.SsmAsyncClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import java.time.Duration
import java.time.Instant

private val logger = KotlinLogging.logger {}

class SsmSecret(
    private val ssmAsyncClient: SsmAsyncClient,
    private val parameterName: String,
    private val cacheTime: Duration
) {

    @Volatile private var value: String? = null
    @Volatile private var readAt: Instant = Instant.MIN

    suspend fun get(): String? {
        if (value == null || Instant.now() >= readAt + cacheTime) {
            read()
        }
        return value
    }

    private suspend fun read() {
        val request = GetParameterRequest.builder().name(parameterName).withDecryption(true).build()

        runCatching { ssmAsyncClient.getParameter(request).await().parameter().value() }
            .onSuccess {
                value = it
                readAt = Instant.now()
            }
            .onFailure { logger.warn(it) { "Cannot read '$parameterName', keeping the copy read before, if any" } }
    }
}
