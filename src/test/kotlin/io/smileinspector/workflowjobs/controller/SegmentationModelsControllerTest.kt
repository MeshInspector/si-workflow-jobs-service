package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.dto.ErrorResponseDto
import io.smileinspector.workflowjobs.dto.ModelListResponseDto
import io.smileinspector.workflowjobs.mock.FORCE_ARRAY_ANSWER
import io.smileinspector.workflowjobs.mock.FORCE_CLIENT_ERROR
import io.smileinspector.workflowjobs.mock.FORCE_EMPTY_ANSWER
import io.smileinspector.workflowjobs.mock.FORCE_SERVER_ERROR
import io.smileinspector.workflowjobs.mock.TEST_MODEL_CLIENT_ERROR_MESSAGE
import io.smileinspector.workflowjobs.mock.TEST_MODEL_OK_RESPONSE
import io.smileinspector.workflowjobs.mock.TEST_ARTICULATION_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN_WITHOUT_PERMISSION

@MicronautTest(transactional = false, environments = [Environment.TEST])
class SegmentationModelsControllerTest(@param:Client("/") val client: HttpClient) : StringSpec() {

    private fun listModels(token: String = TEST_TOKEN) = client.toBlocking().exchange(
        HttpRequest.GET<Any>("/v1/segmentation/models").bearerAuth(token),
        ModelListResponseDto::class.java
    )

    private fun invokeModel(
        modelId: String = "stage1_occlusal_model_v2",
        token: String? = TEST_TOKEN,
        body: Map<String, Any> = mapOf("image_png_b64" to "iVBORw0KGgo=")
    ) = client.toBlocking().exchange(
        HttpRequest.POST("/v1/segmentation/models/$modelId", body)
            .let { if (token == null) it else it.bearerAuth(token) },
        Map::class.java
    )

    private fun invokeModelRaw() = client.toBlocking().retrieve(
        HttpRequest.POST("/v1/segmentation/models/stage1_occlusal_model_v2", mapOf("image_png_b64" to "iVBORw0KGgo="))
            .bearerAuth(TEST_TOKEN)
    )

    init {
        "returns the segmentation model registry on GET /v1/segmentation/models" {
            val response = listModels()
            val body = response.body()

            response.status() shouldBe HttpStatus.OK
            body.models.size shouldBeGreaterThan 0
            body.total shouldBe body.models.size
        }

        "exposes exactly one default model per type" {
            val defaultsByKind = listModels().body().models
                .filter { it.default }
                .groupBy { it.type }

            defaultsByKind.keys.toList() shouldContainExactlyInAnyOrder listOf("occlusal", "cylindrical")
            defaultsByKind.values.forEach { it.size shouldBe 1 }
        }

        "returns models with a non-blank id, name and type" {
            listModels().body().models.forEach { model ->
                model.id.isNotBlank() shouldBe true
                model.name.isNotBlank() shouldBe true
                model.type.isNotBlank() shouldBe true
            }
        }

        "keeps deprecated models in the registry for rollback" {
            val deprecated = listModels().body().models.filter { it.deprecated }

            deprecated.map { it.id } shouldContainExactlyInAnyOrder listOf("stage1_occlusal_model_v1")
        }

        "invokes a model directly" {
            invokeModel().status() shouldBe HttpStatus.OK
        }

        "returns the model document itself, with nothing of ours wrapped around it" {
            invokeModelRaw() shouldBe TEST_MODEL_OK_RESPONSE
        }

        "keeps fields it has no notion of, at every depth" {
            val body = invokeModel().body()

            body.keys shouldContainExactlyInAnyOrder listOf("schema_version", "prediction")
            (body["prediction"] as Map<*, *>).keys shouldContainExactlyInAnyOrder listOf("instances")
        }

        "runs the model again on a repeat call — inference has no side effect here" {
            invokeModel().status() shouldBe HttpStatus.OK
            invokeModel().status() shouldBe HttpStatus.OK
        }

        "rejects a direct invocation without a token" {
            val exception = shouldThrow<HttpClientResponseException> { invokeModel(token = null) }

            exception.status shouldBe HttpStatus.UNAUTHORIZED
        }

        "rejects a direct invocation from a token without the segmentation permission" {
            val exception = shouldThrow<HttpClientResponseException> {
                invokeModel(token = TEST_TOKEN_WITHOUT_PERMISSION)
            }

            exception.status shouldBe HttpStatus.FORBIDDEN
        }

        "maps a model error envelope for a bad request to 400" {
            val exception = shouldThrow<HttpClientResponseException> {
                invokeModel(body = mapOf(FORCE_CLIENT_ERROR to true))
            }

            exception.status shouldBe HttpStatus.BAD_REQUEST
            exception.response.getBody(ErrorResponseDto::class.java)
                .get().message shouldContain TEST_MODEL_CLIENT_ERROR_MESSAGE
        }

        "maps a model error envelope for its own failure to 502 without leaking the detail" {
            val exception = shouldThrow<HttpClientResponseException> {
                invokeModel(body = mapOf(FORCE_SERVER_ERROR to true))
            }

            exception.status shouldBe HttpStatus.BAD_GATEWAY

            val message = exception.response.getBody(ErrorResponseDto::class.java).get().message
            message shouldContain "Inference failed"
            message shouldNotContain "internal inference error"
        }

        "maps an answer that is not a JSON object to 502" {
            val exception = shouldThrow<HttpClientResponseException> {
                invokeModel(body = mapOf(FORCE_ARRAY_ANSWER to true))
            }

            exception.status shouldBe HttpStatus.BAD_GATEWAY
            exception.response.getBody(ErrorResponseDto::class.java).get().message shouldContain "Inference failed"
        }

        "maps an empty answer to 502" {
            val exception = shouldThrow<HttpClientResponseException> {
                invokeModel(body = mapOf(FORCE_EMPTY_ANSWER to true))
            }

            exception.status shouldBe HttpStatus.BAD_GATEWAY
            exception.response.getBody(ErrorResponseDto::class.java).get().message shouldContain "Inference failed"
        }

        "returns 404 for an unknown model id" {
            val exception = shouldThrow<HttpClientResponseException> { invokeModel(modelId = "does-not-exist") }

            exception.status shouldBe HttpStatus.NOT_FOUND
        }

        "reads the registry with the articulation permission, but cannot invoke with it" {
            listModels(TEST_ARTICULATION_TOKEN).status() shouldBe HttpStatus.OK

            shouldThrow<HttpClientResponseException> {
                invokeModel(token = TEST_ARTICULATION_TOKEN)
            }.status shouldBe HttpStatus.FORBIDDEN
        }
    }
}
