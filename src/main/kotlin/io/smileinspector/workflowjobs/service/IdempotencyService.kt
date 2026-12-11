package io.smileinspector.workflowjobs.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Property
import io.micronaut.core.type.Argument
import io.micronaut.serde.ObjectMapper
import io.smileinspector.workflowjobs.entity.IdempotencyRecord
import io.smileinspector.workflowjobs.exception.IdempotencyConflictException
import io.smileinspector.workflowjobs.exception.IdempotencyKeyReusedException
import io.smileinspector.workflowjobs.repository.IdempotencyRepository
import jakarta.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat

private val logger = KotlinLogging.logger {}

const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"

private const val MAX_KEY_LENGTH = 255

private val MAP_OF_ANY: Argument<Map<String, Any?>> = Argument.mapOf(String::class.java, Any::class.java)

data class IdempotentOutcome<T>(val value: T, val statusCode: Int, val replayed: Boolean)

@Singleton
open class IdempotencyService(
    private val idempotencyRepository: IdempotencyRepository,
    private val objectMapper: ObjectMapper,
    @param:Property(name = "idempotency.answer-ttl-hours")
    private val answerTtlHours: Long,
    @param:Property(name = "idempotency.claim-lease-seconds")
    private val claimLeaseSeconds: Long
) {

    /** Built in one place, so the same request always gets the same fingerprint. */
    fun fingerprintOf(route: String, body: Any?): String =
        hash("$route:${body?.let { canonicalJson(it) }.orEmpty()}")

    /** Same body, same hash: sort the keys and drop the fields the caller did not set. */
    private fun canonicalJson(body: Any): String {
        val fields = objectMapper.readValueFromTree(objectMapper.writeValueToTree(body), MAP_OF_ANY)
        return objectMapper.writeValueAsString(canonical(fields.filterValues { it != null }))
    }

    private fun canonical(value: Any?): Any? = when (value) {
        is Map<*, *> -> value.entries
            .sortedBy { it.key.toString() }
            .associateTo(LinkedHashMap()) { it.key.toString() to canonical(it.value) }
        is List<*> -> value.map(::canonical)
        else -> value
    }

    open suspend fun <T : Any> runOnce(
        scope: String,
        idempotencyKey: String,
        requestFingerprint: String,
        responseType: Class<T>,
        successStatus: Int,
        block: suspend () -> T
    ): IdempotentOutcome<T> = claimAndRun(
        scope, idempotencyKey, requestFingerprint, successStatus,
        toJson = { objectMapper.writeValueAsString(it) },
        fromJson = { objectMapper.readValue(it.orEmpty(), Argument.of(responseType)) },
        block = block
    )

    open suspend fun runOnceWithoutBody(
        scope: String,
        idempotencyKey: String,
        requestFingerprint: String,
        successStatus: Int,
        block: suspend () -> Unit
    ): IdempotentOutcome<Unit> = claimAndRun(
        scope, idempotencyKey, requestFingerprint, successStatus,
        toJson = { null },
        fromJson = { },
        block = block
    )

    private suspend fun <T> claimAndRun(
        scope: String,
        idempotencyKey: String,
        requestFingerprint: String,
        successStatus: Int,
        toJson: (T) -> String?,
        fromJson: suspend (String?) -> T,
        block: suspend () -> T
    ): IdempotentOutcome<T> {
        validateKey(idempotencyKey)

        val claim = IdempotencyRecord.claim(
            scope = scope,
            idempotencyKey = idempotencyKey,
            requestFingerprint = requestFingerprint,
            leaseDuration = Duration.ofSeconds(claimLeaseSeconds)
        )

        if (!idempotencyRepository.claim(claim)) {
            val (body, status) = replay(claim.pk, requestFingerprint)
            return IdempotentOutcome(fromJson(body), status, replayed = true)
        }

        val value = try {
            block()
        } catch (exception: Throwable) {
            withContext(NonCancellable) {
                runCatching { idempotencyRepository.release(claim.pk, claim.claimToken) }
                    .onFailure { logger.warn(it) { "Could not release the claim on ${claim.pk}" } }
            }
            throw exception
        }

        // The work is done: if saving the answer fails, the key must still be released.
        withContext(NonCancellable) {
            runCatching {
                idempotencyRepository.complete(
                    record = claim,
                    statusCode = successStatus,
                    responseBody = toJson(value),
                    ttl = Duration.ofHours(answerTtlHours)
                )
            }.onFailure {
                logger.warn(it) { "Could not store the answer for ${claim.pk}, releasing the claim instead" }
                runCatching { idempotencyRepository.release(claim.pk, claim.claimToken) }
            }
        }

        return IdempotentOutcome(value, successStatus, replayed = false)
    }

    /** Called only when the claim failed, so a live record owns the key. */
    private suspend fun replay(pk: String, fingerprint: String): Pair<String?, Int> {
        val existing = idempotencyRepository.find(pk)
            ?: throw IdempotencyConflictException("This idempotency key just changed hands, please retry")

        if (existing.requestFingerprint != fingerprint) {
            throw IdempotencyKeyReusedException("This idempotency key was already used for another request")
        }

        if (existing.inFlight) {
            throw IdempotencyConflictException("A request with this idempotency key is still running")
        }

        logger.info { "Replaying the stored answer for $pk" }
        return existing.responseBody to existing.statusCode
    }

    private fun validateKey(idempotencyKey: String) {
        require(idempotencyKey.isNotBlank()) { "$IDEMPOTENCY_KEY_HEADER must not be blank" }
        require(idempotencyKey.length <= MAX_KEY_LENGTH) {
            "$IDEMPOTENCY_KEY_HEADER must not exceed $MAX_KEY_LENGTH characters"
        }
    }

    private fun hash(source: String): String = HexFormat.of()
        .formatHex(MessageDigest.getInstance("SHA-256").digest(source.toByteArray()))
}
