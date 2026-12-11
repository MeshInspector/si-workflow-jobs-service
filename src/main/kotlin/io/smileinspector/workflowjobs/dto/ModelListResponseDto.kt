package io.smileinspector.workflowjobs.dto

import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Schema(description = "List of models available to the caller")
data class ModelListResponseDto(
    val models: List<ModelDto>,
    val total: Int = models.size
)
