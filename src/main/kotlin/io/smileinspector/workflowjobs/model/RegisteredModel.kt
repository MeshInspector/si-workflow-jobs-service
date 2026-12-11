package io.smileinspector.workflowjobs.model

import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.config.naming.SnakeCaseStrategy

@Serdeable(naming = SnakeCaseStrategy::class)
data class RegisteredModel(
    val modelId: String,
    /** `occlusal`, `cylindrical` */
    val type: String,
    val name: String,
    val description: String = "",
    val deprecated: Boolean = false,
    val default: Boolean = false,
    val lambdaFunctionName: String
)
