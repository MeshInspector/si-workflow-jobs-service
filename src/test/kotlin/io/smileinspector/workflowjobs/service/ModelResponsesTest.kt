package io.smileinspector.workflowjobs.service

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.smileinspector.workflowjobs.exception.InferenceFailedException

class ModelResponsesTest : StringSpec({

    "passes a successful response through untouched" {
        val response = mapOf<String, Any?>(
            "schema_version" to 1,
            "prediction" to mapOf("instances" to emptyList<Any>())
        )

        response.failOnModelError("m") shouldBe response
    }

    "treats a null error as no error" {
        val response = mapOf<String, Any?>("error" to null, "schema_version" to 1)

        response.failOnModelError("m") shouldBe response
    }

    "turns a client input error into a 400 and keeps the caller's own message" {
        listOf("ClientInputError", "JSONDecodeError").forEach { type ->
            val exception = shouldThrow<IllegalArgumentException> {
                mapOf<String, Any?>("error" to mapOf("type" to type, "message" to "image_png_b64 is required"))
                    .failOnModelError("stage1_occlusal_model_v2")
            }

            exception.message shouldContain "stage1_occlusal_model_v2"
            exception.message shouldContain "image_png_b64 is required"
        }
    }

    "turns any other error type into an inference failure" {
        val exception = shouldThrow<InferenceFailedException> {
            mapOf<String, Any?>("error" to mapOf("type" to "ServerError", "message" to "boom"))
                .failOnModelError("m")
        }

        exception.message shouldContain "ServerError"
    }

    "treats an error without a type as an inference failure" {
        shouldThrow<InferenceFailedException> {
            mapOf<String, Any?>("error" to mapOf("message" to "boom")).failOnModelError("m")
        }.message shouldContain "UnknownError"
    }

    "treats a non-object error as an inference failure" {
        shouldThrow<InferenceFailedException> {
            mapOf<String, Any?>("error" to "boom").failOnModelError("m")
        }.message shouldContain "boom"
    }
})
