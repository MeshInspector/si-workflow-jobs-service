package io.smileinspector.workflowjobs.auth.apikey

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.micronaut.http.HttpRequest
import io.mockk.every
import io.mockk.mockk
import io.smileinspector.workflowjobs.exception.InternalApiKeyUnavailableException
import io.smileinspector.workflowjobs.exception.InvalidApiKeyException
import software.amazon.awssdk.services.ssm.SsmAsyncClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import software.amazon.awssdk.services.ssm.model.GetParameterResponse
import software.amazon.awssdk.services.ssm.model.Parameter
import software.amazon.awssdk.services.ssm.model.ParameterNotFoundException
import java.util.concurrent.CompletableFuture

private const val PARAMETER = "/services/workflow-jobs-service/INTERNAL_API_KEY"

private fun responseOf(value: String) = GetParameterResponse.builder()
    .parameter(Parameter.builder().name(PARAMETER).value(value).build())
    .build()

private fun ssmAnswering(vararg futures: CompletableFuture<GetParameterResponse>): SsmAsyncClient = mockk {
    every { getParameter(any<GetParameterRequest>()) } returnsMany futures.toList()
}

private fun loadedValidator(client: SsmAsyncClient) =
    InternalApiKeyValidator(client, PARAMETER).also { it.refresh() }

class InternalApiKeyValidatorTest : StringSpec({

    "accepts the key published in SSM" {
        val validator = loadedValidator(ssmAnswering(CompletableFuture.completedFuture(responseOf("s3cret"))))

        validator.verify("s3cret")
    }

    "rejects a wrong, missing or blank key" {
        val validator = loadedValidator(ssmAnswering(CompletableFuture.completedFuture(responseOf("s3cret"))))

        shouldThrow<InvalidApiKeyException> { validator.verify("wrong") }
        shouldThrow<InvalidApiKeyException> { validator.verify(null) }
        shouldThrow<InvalidApiKeyException> { validator.verify("   ") }
    }

    "answers 503, not 401, while the key has never loaded" {
        val client = ssmAnswering(CompletableFuture.failedFuture(ParameterNotFoundException.builder().build()))
        val validator = loadedValidator(client)

        val exception = shouldThrow<InternalApiKeyUnavailableException> { validator.verify("s3cret") }

        exception.status.code shouldBe 503
    }

    "keeps serving the loaded key when a refresh fails" {
        val validator = loadedValidator(
            ssmAnswering(
                CompletableFuture.completedFuture(responseOf("s3cret")),
                CompletableFuture.failedFuture(RuntimeException("ssm is unreachable"))
            )
        )

        validator.refresh()

        validator.verify("s3cret")
    }

    "picks up a rotated key without a redeploy" {
        val validator = loadedValidator(
            ssmAnswering(
                CompletableFuture.completedFuture(responseOf("old")),
                CompletableFuture.completedFuture(responseOf("new"))
            )
        )

        validator.refresh()

        validator.verify("new")
        shouldThrow<InvalidApiKeyException> { validator.verify("old") }
    }

    // A suspend fun has an extra Continuation parameter, so this fails if `suspend` is added.
    "the request filter is not a suspend function" {
        val method = InternalApiKeyFilter::class.java
            .getDeclaredMethod("verifyApiKey", HttpRequest::class.java)

        method.parameterCount shouldBe 1
    }
})
