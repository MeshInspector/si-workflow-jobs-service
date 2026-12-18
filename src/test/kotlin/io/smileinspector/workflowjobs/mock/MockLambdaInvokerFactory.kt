package io.smileinspector.workflowjobs.mock

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.smileinspector.workflowjobs.auth.apikey.INTERNAL_API_KEY_HEADER
import io.smileinspector.workflowjobs.auth.apikey.InternalApiKeyValidator
import io.smileinspector.workflowjobs.exception.InvalidApiKeyException
import io.smileinspector.workflowjobs.service.LambdaInvoker
import jakarta.inject.Singleton

const val TEST_INTERNAL_API_KEY = "test-internal-api-key"

/** Request keys that make the fake model answer 200 with an error object, like a real model does. */
const val FORCE_CLIENT_ERROR = "__force_client_error"
const val FORCE_SERVER_ERROR = "__force_server_error"

/** Makes the fake model return an array, which this service cannot read as a `Map`. */
const val FORCE_ARRAY_ANSWER = "__force_array_answer"
const val FORCE_EMPTY_ANSWER = "__force_empty_answer"

const val TEST_MODEL_CLIENT_ERROR_MESSAGE = "image_png_b64: 'image_png_b64' is a required property"

/** Like a real model answer: nested fields this service has no type for. */
const val TEST_MODEL_OK_RESPONSE = """{"schema_version":1,"prediction":{"instances":[]}}"""

/** A tooth positioning model answer, shortened to one tooth. */
const val TEST_FINAL_POSITION_RESPONSE = """{"model_id":"pnnext_v15_v2_aws","adapter":"pnnext_v15_v2_aws",""" +
    """"output_rotation_mode":"matrix","teeth":{"08":{"Name":"MeshLib Transform","UniformScale":true,""" +
    """"XF":{"A":{"rowX":{"x":1.0,"y":0.0,"z":0.0},"rowY":{"x":0.0,"y":1.0,"z":0.0},""" +
    """"rowZ":{"x":0.0,"y":0.0,"z":1.0}},"b":{"x":-2.1,"y":-0.7,"z":2.2}}}}}"""

private const val CLIENT_ERROR_RESPONSE =
    """{"error":{"type":"ClientInputError","message":"$TEST_MODEL_CLIENT_ERROR_MESSAGE"}}"""

private const val SERVER_ERROR_RESPONSE =
    """{"error":{"type":"ServerError","message":"internal inference error"}}"""

@Factory
class MockLambdaInvokerFactory {

    @Singleton
    @Replaces(LambdaInvoker::class)
    fun mockLambdaInvoker(): LambdaInvoker = mockk<LambdaInvoker> {
        coEvery { invokeAsync(any(), any()) } returns Unit

        coEvery { invokeSync(any(), any()) } answers {
            val payload = secondArg<String>()
            when {
                payload.contains(FORCE_CLIENT_ERROR) -> CLIENT_ERROR_RESPONSE
                payload.contains(FORCE_SERVER_ERROR) -> SERVER_ERROR_RESPONSE
                payload.contains(FORCE_ARRAY_ANSWER) -> """[{"instances":[]}]"""
                payload.contains(FORCE_EMPTY_ANSWER) -> ""
                firstArg<String>().startsWith("ml-tooth-positioning-") -> TEST_FINAL_POSITION_RESPONSE
                else -> TEST_MODEL_OK_RESPONSE
            }
        }
    }

    @Singleton
    @Replaces(InternalApiKeyValidator::class)
    fun mockInternalApiKeyValidator(): InternalApiKeyValidator = mockk<InternalApiKeyValidator> {
        every { verify(any()) } answers {
            val presented = firstArg<String?>()
            if (presented != TEST_INTERNAL_API_KEY) {
                throw InvalidApiKeyException("Invalid $INTERNAL_API_KEY_HEADER header")
            }
        }
    }
}
