package io.smileinspector.workflowjobs.client

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Property
import io.micronaut.core.type.Argument
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.MutableHttpRequest
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientException
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.http.client.exceptions.ReadTimeoutException
import io.smileinspector.workflowjobs.client.dto.DentalMeshTaskDto
import io.smileinspector.workflowjobs.config.SsmSecret
import io.smileinspector.workflowjobs.exception.DentalMeshRateLimitedException
import io.smileinspector.workflowjobs.exception.DentalMeshUnavailableException
import jakarta.inject.Singleton
import kotlinx.coroutines.reactive.awaitFirst
import software.amazon.awssdk.services.ssm.SsmAsyncClient
import java.time.Duration

private val logger = KotlinLogging.logger {}

private const val TOKEN_HEADER = "token"

val FIELDS_SET_BY_SERVICE = setOf("guid", "url")

@Singleton
open class DentalMeshClient(
    @param:Client(id = "dentalmesh") private val httpClient: HttpClient,
    @param:Client(id = "dentalmesh-submit") private val submitHttpClient: HttpClient,
    private val ssmAsyncClient: SsmAsyncClient,
    @param:Property(name = "dentalmesh.token-parameter-name") private val tokenParameterName: String,
    @param:Property(name = "dentalmesh.token-cache-ttl-seconds") tokenCacheSeconds: Long
) {

    private val token = SsmSecret(ssmAsyncClient, tokenParameterName, Duration.ofSeconds(tokenCacheSeconds))

    open suspend fun submit(guid: String, url: String, parameters: Map<String, Any?>): Boolean {
        val startedAt = System.nanoTime()
        try {
            return trySubmit(guid, url, parameters)
        } finally {
            logger.info { "Submit of task $guid took ${(System.nanoTime() - startedAt) / 1_000_000} ms" }
        }
    }

    private suspend fun trySubmit(guid: String, url: String, parameters: Map<String, Any?>): Boolean = try {
        val body = mapOf("guid" to guid, "url" to url) + (parameters - FIELDS_SET_BY_SERVICE)
        send(submitHttpClient, HttpRequest.POST("/v2/task", body), Map::class.java)
        true
    } catch (exception: HttpClientResponseException) {
        when (exception.status) {
            HttpStatus.CONFLICT -> false
            HttpStatus.UNPROCESSABLE_ENTITY -> throw IllegalArgumentException(
                "parameters refused: ${exception.refusedFields()}",
                exception
            )
            else -> throw exception.toDomain()
        }
    } catch (exception: DentalMeshUnavailableException) {
        // DentalMesh downloads the archive before it answers, and keeps the task even if we stop waiting.
        if (exception.cause !is ReadTimeoutException) throw exception
        logger.warn { "DentalMesh did not answer the submit of task $guid in time, leaving it to the poller" }
        true
    }

    open suspend fun status(guid: String): DentalMeshTaskDto? = try {
        send(httpClient, HttpRequest.GET<Any>("/v2/task/$guid"), DentalMeshTaskDto::class.java)
    } catch (exception: HttpClientResponseException) {
        if (exception.status == HttpStatus.NOT_FOUND) null else throw exception.toDomain()
    }

    private suspend fun <T : Any> send(client: HttpClient, request: MutableHttpRequest<*>, type: Class<T>): T {
        val key = token.get() ?: throw DentalMeshUnavailableException(
            "DentalMesh token '$tokenParameterName' is not loaded"
        )

        return try {
            client.retrieve(request.header(TOKEN_HEADER, key), type).awaitFirst()
        } catch (exception: HttpClientResponseException) {
            throw exception
        } catch (exception: HttpClientException) {
            throw DentalMeshUnavailableException("DentalMesh request ${request.path} failed", exception)
        }
    }

    private fun HttpClientResponseException.refusedFields(): String {
        val detail = response.getBody(Argument.mapOf(String::class.java, Any::class.java)).orElse(null)?.get("detail")
        val reasons = (detail as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map { error ->
            val field = (error["loc"] as? List<*>).orEmpty().drop(1).joinToString(".")
            listOf(field, error["msg"]).filter { it != null && it != "" }.joinToString(": ")
        }
        return reasons.filter { it.isNotBlank() }.joinToString("; ").ifBlank { "invalid value" }
    }

    private fun HttpClientResponseException.toDomain() = if (status == HttpStatus.TOO_MANY_REQUESTS) {
        DentalMeshRateLimitedException("DentalMesh answered 429")
    } else {
        DentalMeshUnavailableException("DentalMesh answered ${status.code}", this)
    }
}
