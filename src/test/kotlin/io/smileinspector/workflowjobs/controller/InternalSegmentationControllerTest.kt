package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.mock.TEST_INTERNAL_API_KEY
import java.util.UUID

@MicronautTest(transactional = false, environments = [Environment.TEST])
class InternalSegmentationControllerTest(@param:Client("/") val client: HttpClient) : StringSpec() {

    private fun callback(
        jobUid: String = UUID.randomUUID().toString(),
        apiKey: String? = TEST_INTERNAL_API_KEY,
        status: String = "Completed"
    ) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/segmentation/$jobUid/callback", JobCallbackDto(status = status))
            .let { if (apiKey == null) it else it.header(INTERNAL_API_KEY_HEADER, apiKey) },
        Unit::class.java
    )

    init {
        "rejects a callback without a valid api key" {
            val exception = shouldThrow<HttpClientResponseException> { callback(apiKey = "wrong-key") }

            exception.status shouldBe HttpStatus.UNAUTHORIZED
        }

        "rejects a callback with no api key at all" {
            val exception = shouldThrow<HttpClientResponseException> { callback(apiKey = null) }

            exception.status shouldBe HttpStatus.UNAUTHORIZED
        }

        "rejects a callback carrying an unknown status" {
            val exception = shouldThrow<HttpClientResponseException> { callback(status = "Whatever") }

            exception.status shouldBe HttpStatus.BAD_REQUEST
        }

        "returns 404 when the path names an unknown job type" {
            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/unknown/${UUID.randomUUID()}/callback", JobCallbackDto(status = "Completed"))
                        .header(INTERNAL_API_KEY_HEADER, TEST_INTERNAL_API_KEY),
                    Unit::class.java
                )
            }

            exception.status shouldBe HttpStatus.NOT_FOUND
        }

        "returns 404 when the path names an unknown job" {
            val exception = shouldThrow<HttpClientResponseException> { callback() }

            exception.status shouldBe HttpStatus.NOT_FOUND
        }
    }
}
