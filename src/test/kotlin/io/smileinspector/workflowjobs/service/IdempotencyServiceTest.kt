package io.smileinspector.workflowjobs.service

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.micronaut.context.env.Environment
import io.micronaut.serde.annotation.Serdeable
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.dto.segmentation.StartSegmentationRequestDto
import io.smileinspector.workflowjobs.entity.IdempotencyRecord
import io.smileinspector.workflowjobs.exception.IdempotencyConflictException
import io.smileinspector.workflowjobs.exception.IdempotencyKeyReusedException
import io.smileinspector.workflowjobs.repository.IdempotencyRepository
import java.time.Duration
import java.time.Instant
import java.util.UUID

@Serdeable
data class Answer(val value: String)

/** The start body before `metadata` was added to it. */
@Serdeable
data class OlderStartBody(val occlusalModelId: String? = null, val cylindricalModelId: String? = null)

@MicronautTest(transactional = false, environments = [Environment.TEST])
class IdempotencyServiceTest(
    private val service: IdempotencyService,
    private val repository: IdempotencyRepository
) : StringSpec() {

    private val scope = UUID.randomUUID().toString()

    /** The service builds it, so a record planted by hand matches a real request. */
    private fun fingerprint(body: Any? = null) = service.fingerprintOf("POST /x", body)

    private suspend fun run(
        key: String,
        fingerprint: String = fingerprint(),
        block: suspend () -> Answer = { Answer("first") }
    ) = service.runOnce(scope, key, fingerprint, Answer::class.java, 201, block = block)

    init {
        "runs the block once and replays the stored answer afterwards" {
            val key = UUID.randomUUID().toString()
            var calls = 0

            val first = run(key) { calls++; Answer("first") }
            val second = run(key) { calls++; Answer("second") }

            calls shouldBe 1
            first.replayed shouldBe false
            second.replayed shouldBe true
            second.value shouldBe Answer("first")
            second.statusCode shouldBe 201
        }

        "gives the same fingerprint to a body that only gained a new optional field" {
            fingerprint(OlderStartBody()) shouldBe fingerprint(StartSegmentationRequestDto())
            fingerprint(OlderStartBody(occlusalModelId = "m")) shouldBe
                fingerprint(StartSegmentationRequestDto(occlusalModelId = "m"))
        }

        "gives the same fingerprint whatever order the metadata keys came in" {
            fingerprint(StartSegmentationRequestDto(metadata = linkedMapOf("method" to "a", "caseName" to "b"))) shouldBe
                fingerprint(StartSegmentationRequestDto(metadata = linkedMapOf("caseName" to "b", "method" to "a")))
        }

        "tells a null inside metadata apart from a missing key" {
            fingerprint(StartSegmentationRequestDto(metadata = mapOf("postprocess" to null))) shouldNotBe
                fingerprint(StartSegmentationRequestDto(metadata = emptyMap()))
        }

        "rejects the same key used for a different request" {
            val key = UUID.randomUUID().toString()
            run(key)

            shouldThrow<IdempotencyKeyReusedException> { run(key, fingerprint = fingerprint(mapOf("a" to 1))) }
        }

        "refuses a key whose first request is still running" {
            val key = UUID.randomUUID().toString()
            repository.claim(
                IdempotencyRecord.claim(scope, key, fingerprint(), Duration.ofMinutes(10))
            ) shouldBe true

            shouldThrow<IdempotencyConflictException> { run(key) }
        }

        "releases the key when the block fails, so a retry can run" {
            val key = UUID.randomUUID().toString()

            shouldThrow<IllegalStateException> { run(key) { error("boom") } }
            repository.find(IdempotencyRecord.key(scope, key)) shouldBe null

            run(key).value shouldBe Answer("first")
        }

        // Loose bounds: the point is that the two TTLs are very different.
        "gives a running claim a short life and a stored answer a long one" {
            val key = UUID.randomUUID().toString()
            val pk = IdempotencyRecord.key(scope, key)
            val now = Instant.now().epochSecond

            repository.claim(IdempotencyRecord.claim(scope, key, "f", Duration.ofMinutes(10)))
            val claimed = repository.find(pk).shouldNotBeNull()
            claimed.inFlight shouldBe true
            claimed.expiresAt shouldBeLessThan now + Duration.ofHours(1).seconds

            repository.complete(claimed, 201, "{}", Duration.ofHours(24))
            val completed = repository.find(pk).shouldNotBeNull()
            completed.inFlight shouldBe false
            completed.expiresAt shouldBeGreaterThan now + Duration.ofHours(20).seconds
        }

        "replays a body-less answer as a status code alone" {
            val key = UUID.randomUUID().toString()
            var calls = 0

            service.runOnceWithoutBody(scope, key, "POST /y", 200) { calls++ }
            val second = service.runOnceWithoutBody(scope, key, "POST /y", 200) { calls++ }

            calls shouldBe 1
            second.replayed shouldBe true
            second.statusCode shouldBe 200
        }

        "keeps one key separate per scope, so two users cannot collide" {
            val key = UUID.randomUUID().toString()
            val otherScope = UUID.randomUUID().toString()

            run(key) { Answer("mine") }
            val theirs = service.runOnce(
                otherScope, key, fingerprint(), Answer::class.java, 201
            ) { Answer("theirs") }

            theirs.replayed shouldBe false
            theirs.value shouldBe Answer("theirs")
        }

        // DynamoDB deletes expired items late, so the TTL is also checked on read.
        "takes over a claim left behind by a dead process once its TTL has passed" {
            val key = UUID.randomUUID().toString()
            repository.claim(
                IdempotencyRecord.claim(scope, key, fingerprint(), Duration.ofMinutes(-10))
            ) shouldBe true

            val outcome = run(key) { Answer("second holder") }

            outcome.replayed shouldBe false
            outcome.value shouldBe Answer("second holder")
        }

        "stops replaying a stored answer once its TTL has passed" {
            val key = UUID.randomUUID().toString()
            val pk = IdempotencyRecord.key(scope, key)

            run(key) { Answer("first") }
            repository.complete(repository.find(pk).shouldNotBeNull(), 201, """{"value":"first"}""", Duration.ofHours(-1))

            run(key) { Answer("second") }.value shouldBe Answer("second")
        }

        // Otherwise the old owner could overwrite or delete the new owner's claim.
        "refuses a write from a holder the key has moved on from" {
            val key = UUID.randomUUID().toString()
            val pk = IdempotencyRecord.key(scope, key)
            val abandoned = IdempotencyRecord.claim(scope, key, fingerprint(), Duration.ofMinutes(-10))
            repository.claim(abandoned) shouldBe true

            run(key) { Answer("second holder") }.replayed shouldBe false

            repository.complete(abandoned, 201, """{"value":"first"}""", Duration.ofHours(24)) shouldBe false
            repository.release(pk, abandoned.claimToken) shouldBe false

            repository.find(pk).shouldNotBeNull().responseBody shouldBe """{"value":"second holder"}"""
        }

        "rejects a blank or oversized key" {
            shouldThrow<IllegalArgumentException> { run(" ") }
            shouldThrow<IllegalArgumentException> { run("k".repeat(256)) }
        }
    }
}
