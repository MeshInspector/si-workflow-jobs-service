package io.smileinspector.workflowjobs.service

import io.micronaut.core.type.Argument
import io.micronaut.serde.ObjectMapper
import io.smileinspector.workflowjobs.exception.InferenceFailedException
import io.smileinspector.workflowjobs.model.RegisteredModel
import jakarta.inject.Singleton

@Singleton
open class ModelInvoker(
    private val lambdaInvoker: LambdaInvoker,
    private val objectMapper: ObjectMapper
) {

    open suspend fun invoke(model: RegisteredModel, payload: Map<String, Any?>): Map<String, Any?> {
        val raw = lambdaInvoker.invokeSync(model.lambdaFunctionName, objectMapper.writeValueAsString(payload))

        return parseModelAnswer(model.modelId, raw).failOnModelError(model.modelId)
    }

    private fun parseModelAnswer(modelId: String, raw: String): Map<String, Any?> {
        if (raw.isBlank()) {
            throw InferenceFailedException("Model '$modelId' answered with an empty payload")
        }

        return try {
            objectMapper.readValue(raw, Argument.mapOf(String::class.java, Any::class.java))
        } catch (exception: Exception) {
            throw InferenceFailedException("Model '$modelId' answered with something other than a JSON object", exception)
        }
    }
}
