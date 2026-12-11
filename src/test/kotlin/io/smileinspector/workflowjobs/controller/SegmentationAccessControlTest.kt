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
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.segmentation.CreateSegmentationRequestDto
import io.smileinspector.workflowjobs.dto.ModelListResponseDto
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN_WITHOUT_CASES
import io.smileinspector.workflowjobs.mock.TEST_TOKEN_WITHOUT_PERMISSION
import java.util.UUID

@MicronautTest(transactional = false, environments = [Environment.TEST])
class SegmentationAccessControlTest(@param:Client("/") val client: HttpClient) : StringSpec() {

    private fun initRequest(token: String?) = HttpRequest.POST(
        "/v1/segmentation",
        CreateSegmentationRequestDto("CASE-1", listOf(CreateSegmentationRequestDto.FileDto("scans/upper.ply")))
    ).let { if (token == null) it else it.bearerAuth(token) }

    private fun statusRequest(token: String?) =
        HttpRequest.GET<Any>("/v1/segmentation/${UUID.randomUUID()}")
            .let { if (token == null) it else it.bearerAuth(token) }

    private fun modelsRequest(token: String?) =
        HttpRequest.GET<Any>("/v1/segmentation/models")
            .let { if (token == null) it else it.bearerAuth(token) }

    init {
        "POST /v1/segmentation without a token is 401" {
            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(initRequest(null), JobCreatedResponseDto::class.java)
            }

            exception.status shouldBe HttpStatus.UNAUTHORIZED
        }

        "POST /v1/segmentation without allow_ai_segmentation is 403" {
            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking()
                    .exchange(initRequest(TEST_TOKEN_WITHOUT_PERMISSION), JobCreatedResponseDto::class.java)
            }

            exception.status shouldBe HttpStatus.FORBIDDEN
        }

        "POST /v1/segmentation without reading and writing cases is 403" {
            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(initRequest(TEST_TOKEN_WITHOUT_CASES), JobCreatedResponseDto::class.java)
            }

            exception.status shouldBe HttpStatus.FORBIDDEN
        }

        "POST /v1/segmentation with allow_ai_segmentation is allowed" {
            client.toBlocking()
                .exchange(initRequest(TEST_TOKEN), JobCreatedResponseDto::class.java)
                .status() shouldBe HttpStatus.CREATED
        }

        "GET status without a token is 401" {
            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(statusRequest(null), String::class.java)
            }

            exception.status shouldBe HttpStatus.UNAUTHORIZED
        }

        "GET status without allow_ai_segmentation is 403" {
            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(statusRequest(TEST_TOKEN_WITHOUT_PERMISSION), String::class.java)
            }

            exception.status shouldBe HttpStatus.FORBIDDEN
        }

        "GET models without a token is 401" {
            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(modelsRequest(null), ModelListResponseDto::class.java)
            }

            exception.status shouldBe HttpStatus.UNAUTHORIZED
        }

        "GET models without allow_ai_segmentation is 403" {
            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking()
                    .exchange(modelsRequest(TEST_TOKEN_WITHOUT_PERMISSION), ModelListResponseDto::class.java)
            }

            exception.status shouldBe HttpStatus.FORBIDDEN
        }

        "GET /status stays anonymous" {
            client.toBlocking()
                .exchange(HttpRequest.GET<Any>("/status"), String::class.java)
                .status() shouldBe HttpStatus.OK
        }

        "the registry and the invocation next to it both take the token" {
            client.toBlocking()
                .exchange(modelsRequest(TEST_TOKEN), ModelListResponseDto::class.java)
                .status() shouldBe HttpStatus.OK

            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST("/v1/segmentation/models/stage1_occlusal_model_v2", emptyMap<String, Any>()),
                    String::class.java
                )
            }

            exception.status shouldBe HttpStatus.UNAUTHORIZED
        }

        "the internal callback is gated by the api key, not the JWT" {
            val exception = shouldThrow<HttpClientResponseException> {
                client.toBlocking().exchange(
                    HttpRequest.POST(
                        "/v1/segmentation/${UUID.randomUUID()}/callback",
                        mapOf("status" to "Completed")
                    ),
                    String::class.java
                )
            }

            exception.status shouldBe HttpStatus.UNAUTHORIZED
        }
    }
}
