package io.smileinspector.workflowjobs.service

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.micronaut.context.env.Environment
import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.smileinspector.workflowjobs.exception.ModelNotFoundException
import io.smileinspector.workflowjobs.exception.RegistryUnavailableException
import software.amazon.awssdk.services.ssm.SsmAsyncClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import software.amazon.awssdk.services.ssm.model.GetParameterResponse
import software.amazon.awssdk.services.ssm.model.Parameter
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException
import java.util.concurrent.CompletableFuture

private const val PARAMETER = "/services/ml-ios-segmentation/MODELS_REGISTRY"

/** Single quotes keep the JSON readable; a raw string that ends with a quote breaks parsing. */
private fun json(text: String) = text.replace('\'', '"')

private fun entry(
    modelId: String,
    type: String = "occlusal",
    default: Boolean = true,
    extra: String = ""
) = json(
    "{'model_id':'$modelId','type':'$type','name':'n','description':'d','deprecated':false," +
        "'default':$default,'lambda_function_name':'ml-ios-$modelId-lambda'$extra}"
)

private fun registry(vararg entries: String) = entries.joinToString(",", prefix = "[", postfix = "]")

@MicronautTest(transactional = false, environments = [Environment.TEST])
class ModelRegistryServiceTest(private val objectMapper: ObjectMapper) : StringSpec() {

    private fun ssmReturning(value: String): SsmAsyncClient = mockk {
        every { getParameter(any<GetParameterRequest>()) } returns CompletableFuture.completedFuture(
            GetParameterResponse.builder().parameter(Parameter.builder().value(value).build()).build()
        )
    }

    private fun serviceOf(client: SsmAsyncClient, ttlSeconds: Long = 300, refreshRetrySeconds: Long = 0) =
        ModelRegistryService(client, objectMapper, PARAMETER, ttlSeconds, refreshRetrySeconds)

    init {
        "ignores fields the service does not model" {
            val client = ssmReturning(
                registry(entry("m1", extra = json(",'trained_at':'2026-01-02','f1':0.91")))
            )

            serviceOf(client).resolve("m1").modelId shouldBe "m1"
        }

        "resolves the model asked for" {
            val client = ssmReturning(registry(entry("m1"), entry("m2", type = "cylindrical")))

            val resolved = serviceOf(client).resolve("m2")

            resolved.modelId shouldBe "m2"
            resolved.type shouldBe "cylindrical"
        }

        "a duplicated id resolves to the first entry" {
            val client = ssmReturning(
                registry(
                    entry("m1", extra = json(",'which':'first'")),
                    json(
                        "{'model_id':'m1','type':'occlusal','name':'n','description':'d','deprecated':false," +
                            "'default':false,'lambda_function_name':'ml-ios-second-lambda','which':'second'}"
                    )
                )
            )

            val resolved = serviceOf(client).resolve("m1")

            resolved.lambdaFunctionName shouldContain "ml-ios-m1-lambda"
        }

        "picks the default of a type" {
            val client = ssmReturning(
                registry(
                    entry("m1", default = false),
                    entry("m2", default = true),
                    entry("m3", type = "cylindrical", default = true)
                )
            )

            serviceOf(client).defaultForType("occlusal").modelId shouldBe "m2"
            serviceOf(client).defaultForType("cylindrical").modelId shouldBe "m3"
        }

        "reports a type with no default as unavailable" {
            val client = ssmReturning(registry(entry("m1", default = false)))

            shouldThrow<RegistryUnavailableException> { serviceOf(client).defaultForType("occlusal") }
        }

        "reports an unknown type as unavailable" {
            val client = ssmReturning(registry(entry("m1")))

            shouldThrow<RegistryUnavailableException> { serviceOf(client).defaultForType("panoramic") }
        }

        "reports an unknown id as not found" {
            val client = ssmReturning(registry(entry("m1")))

            shouldThrow<ModelNotFoundException> { serviceOf(client).resolve("nope") }
        }

        "fails rather than serving an empty registry" {
            shouldThrow<RegistryUnavailableException> { serviceOf(ssmReturning("[]")).listModels() }
        }

        "reads the parameter once per cache window" {
            val client = ssmReturning(registry(entry("m1")))
            val service = serviceOf(client)

            service.resolve("m1")
            service.resolve("m1")
            service.listModels()

            verify(exactly = 1) { client.getParameter(any<GetParameterRequest>()) }
        }

        "serves the cached copy when a refresh fails" {
            val client = mockk<SsmAsyncClient> {
                every { getParameter(any<GetParameterRequest>()) } returns CompletableFuture.completedFuture(
                    GetParameterResponse.builder()
                        .parameter(Parameter.builder().value(registry(entry("m1"))).build())
                        .build()
                ) andThen CompletableFuture.failedFuture(
                    ParameterNotFoundException.builder().message("gone").build()
                )
            }
            // Negative, not 0: a zero TTL expires only after the clock ticks, which may not happen between
            // two quick calls on a coarse clock.
            val service = serviceOf(client, ttlSeconds = -1)

            service.resolve("m1").modelId shouldBe "m1"
            service.resolve("m1").modelId shouldBe "m1"

            verify(exactly = 2) { client.getParameter(any<GetParameterRequest>()) }
        }

        // With a zero retry window the cache stays expired, so every call waits for a new failing SSM
        // request, and an SSM outage blocks the API.
        "stops re-reading SSM for the length of the retry window after a failed refresh" {
            val client = mockk<SsmAsyncClient> {
                every { getParameter(any<GetParameterRequest>()) } returns CompletableFuture.completedFuture(
                    GetParameterResponse.builder()
                        .parameter(Parameter.builder().value(registry(entry("m1"))).build())
                        .build()
                ) andThen CompletableFuture.failedFuture(
                    ParameterNotFoundException.builder().message("gone").build()
                )
            }
            val service = serviceOf(client, ttlSeconds = -1, refreshRetrySeconds = 60)

            repeat(4) { service.resolve("m1").modelId shouldBe "m1" }

            verify(exactly = 2) { client.getParameter(any<GetParameterRequest>()) }
        }
    }
}
