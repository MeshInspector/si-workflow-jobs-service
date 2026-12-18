package io.smileinspector.workflowjobs.controller

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.coVerify
import io.smileinspector.workflowjobs.dto.ModelListResponseDto
import io.smileinspector.workflowjobs.mock.TEST_FINAL_POSITION_RESPONSE
import io.smileinspector.workflowjobs.mock.TEST_FINAL_POSITION_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_ROOT_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN
import io.smileinspector.workflowjobs.mock.TEST_TOKEN_WITHOUT_PERMISSION
import io.smileinspector.workflowjobs.service.LambdaInvoker

private const val MODELS_PATH = "/v1/final-position/models"

@MicronautTest(transactional = false, environments = [Environment.TEST])
class FinalPositionModelsControllerTest(
    @param:Client("/") val client: HttpClient,
    private val lambdaInvoker: LambdaInvoker
) : StringSpec() {

    private fun listModels(token: String? = TEST_FINAL_POSITION_TOKEN) = client.toBlocking().exchange(
        HttpRequest.GET<Any>(MODELS_PATH).let { if (token == null) it else it.bearerAuth(token) },
        ModelListResponseDto::class.java
    )

    private fun invokeModel(modelId: String = "pnnext_v15_v2_aws", token: String? = TEST_FINAL_POSITION_TOKEN) =
        client.toBlocking().retrieve(
            HttpRequest.POST("$MODELS_PATH/$modelId", mapOf("zip_bytes_b64" to "UEsDBA==", "locked_teeth" to listOf("4", 18)))
                .let { if (token == null) it else it.bearerAuth(token) }
        )

    init {
        "lists the tooth positioning registry" {
            val body = listModels().body()

            body.models.map { it.id } shouldContainExactly listOf("pnnext_v2_aws", "pnnext_v15_v2_aws")
            body.models.map { it.default } shouldContainExactly listOf(false, true)
            body.models.map { it.type }.distinct() shouldContainExactly listOf("final_position")
            body.total shouldBe 2
        }

        "invokes a model and returns its answer unchanged" {
            invokeModel() shouldBe TEST_FINAL_POSITION_RESPONSE

            coVerify {
                lambdaInvoker.invokeSync(
                    "ml-tooth-positioning-test-pnnext_v15_v2_aws-lambda",
                    match { it.contains(""""locked_teeth":["4",18]""") }
                )
            }
        }

        "refuses an unknown model and a segmentation model with 404" {
            listOf("does-not-exist", "stage1_occlusal_model_v2").forEach { modelId ->
                shouldThrow<HttpClientResponseException> { invokeModel(modelId) }.status shouldBe HttpStatus.NOT_FOUND
            }
        }

        "takes allow_ai_final_position or root_admin" {
            listModels(TEST_ROOT_TOKEN).status() shouldBe HttpStatus.OK
            invokeModel(token = TEST_ROOT_TOKEN) shouldBe TEST_FINAL_POSITION_RESPONSE

            shouldThrow<HttpClientResponseException> { listModels(null) }.status shouldBe HttpStatus.UNAUTHORIZED
            listOf(TEST_TOKEN, TEST_TOKEN_WITHOUT_PERMISSION).forEach { token ->
                shouldThrow<HttpClientResponseException> { listModels(token) }.status shouldBe HttpStatus.FORBIDDEN
                shouldThrow<HttpClientResponseException> { invokeModel(token = token) }
                    .status shouldBe HttpStatus.FORBIDDEN
            }
        }
    }
}
