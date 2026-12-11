package io.smileinspector.workflowjobs.service

import io.smileinspector.workflowjobs.exception.InferenceFailedException

private val CLIENT_ERROR_TYPES = setOf("ClientInputError", "JSONDecodeError")

/** A failed model returns an error object instead of failing, so `functionError` stays null. */
fun Map<String, Any?>.failOnModelError(modelId: String): Map<String, Any?> {
    val raw = this["error"] ?: return this
    val fields = raw as? Map<*, *>
    val type = fields?.get("type")?.toString()?.takeIf { it.isNotBlank() } ?: "UnknownError"
    val message = fields?.get("message")?.toString() ?: raw.toString()

    if (type in CLIENT_ERROR_TYPES) {
        throw IllegalArgumentException("Model '$modelId' rejected the request: $message")
    }

    throw InferenceFailedException("Model '$modelId' failed with $type: $message")
}
