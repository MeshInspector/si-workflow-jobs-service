package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.dto.ModelListResponseDto
import io.smileinspector.workflowjobs.mock.TEST_ARTICULATION_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_MODEL_OK_RESPONSE
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN_WITHOUT_PERMISSION

@MicronautTest(transactional = false, environments = [Environment.TEST])
class ArticulationModelsControllerTest(@param:Client("/") val client: HttpClient) : StringSpec() {

    private fun listModels(token: String? = TEST_ARTICULATION_TOKEN) = client.toBlocking().exchange(
        HttpRequest.GET<Any>("/v1/articulation/models").let { if (token == null) it else it.bearerAuth(token) },
        ModelListResponseDto::class.java
    )

    private fun invokeModel(modelId: String = "articulation_model_v1", token: String? = TEST_ARTICULATION_TOKEN) =
        client.toBlocking().exchange(
            HttpRequest.POST("/v1/articulation/models/$modelId", mapOf("image_png_b64" to "iVBORw0KGgo="))
                .let { if (token == null) it else it.bearerAuth(token) },
            Map::class.java
        )

    init {
        "lists both ids a start accepts, so a client needs one call" {
            val body = listModels().body()

            body.models.map { it.id } shouldContainExactly listOf(
                "articulation_model_v1",
                "stage1_occlusal_model_v1",
                "stage1_occlusal_model_v2"
            )
            body.total shouldBe body.models.size
        }

        "leaves out cylindrical models, and does not change the segmentation registry" {
            listModels().body().models.map { it.type }.distinct() shouldContainExactly
                listOf("articulation", "occlusal")

            val segmentation = client.toBlocking().exchange(
                HttpRequest.GET<Any>("/v1/segmentation/models").bearerAuth(TEST_TOKEN),
                ModelListResponseDto::class.java
            ).body()

            segmentation.models.map { it.type }.distinct() shouldContainExactly listOf("occlusal", "cylindrical")
            segmentation.models.map { it.id } shouldNotContain "articulation_model_v1"
        }

        "invokes an articulation model directly" {
            val response = invokeModel()

            response.status() shouldBe HttpStatus.OK
            client.toBlocking().retrieve(
                HttpRequest.POST("/v1/articulation/models/articulation_model_v1", mapOf("image_png_b64" to "x"))
                    .bearerAuth(TEST_ARTICULATION_TOKEN)
            ) shouldBe TEST_MODEL_OK_RESPONSE
        }

        "refuses to invoke an occlusal model it lists" {
            listModels().body().models.map { it.id } shouldContain "stage1_occlusal_model_v2"

            shouldThrow<HttpClientResponseException> { invokeModel(modelId = "stage1_occlusal_model_v2") }
                .status shouldBe HttpStatus.NOT_FOUND
        }

        "returns 404 for an unknown model id" {
            shouldThrow<HttpClientResponseException> { invokeModel(modelId = "does-not-exist") }
                .status shouldBe HttpStatus.NOT_FOUND
        }

        "takes the articulation permission, not the segmentation one" {
            shouldThrow<HttpClientResponseException> { listModels(token = null) }
                .status shouldBe HttpStatus.UNAUTHORIZED

            listOf(TEST_TOKEN, TEST_TOKEN_WITHOUT_PERMISSION).forEach { token ->
                shouldThrow<HttpClientResponseException> { listModels(token) }.status shouldBe HttpStatus.FORBIDDEN
                shouldThrow<HttpClientResponseException> { invokeModel(token = token) }
                    .status shouldBe HttpStatus.FORBIDDEN
            }
        }
    }
}
