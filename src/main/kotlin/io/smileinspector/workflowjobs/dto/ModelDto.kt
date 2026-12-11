package io.smileinspector.workflowjobs.dto

import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Schema(description = "A model available for workflow jobs")
data class ModelDto(
    @field:Schema(
        description = "Stable model identifier used when submitting a job",
        example = "stage1_occlusal_model_v2"
    )
    val id: String,

    @field:Schema(description = "What this model does", example = "occlusal")
    val type: String,

    @field:Schema(description = "Human readable model name", example = "IOS Occlusal Segmentation v2")
    val name: String,

    @field:Schema(description = "What the model does")
    val description: String,

    @field:Schema(description = "Superseded models stay callable for rollback but should not be used for new work")
    val deprecated: Boolean = false,

    @field:Schema(description = "Whether this model is used for its type when no model is explicitly requested")
    val default: Boolean = false
)
