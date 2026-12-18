package io.smileinspector.workflowjobs.dto.finalposition

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.workflowjobs.dto.METADATA_DESCRIPTION
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Introspected
@Schema(description = "Which model to run and which teeth stay. All optional; omit the body to use the defaults.")
data class StartFinalPositionRequestDto(
    @field:Schema(
        description = "Overrides the model. Defaults to the one marked `default` in `GET /v1/final-position/models`."
    )
    val modelId: String? = null,

    @field:Schema(description = "Teeth that must stay where they are, by their number in the ZIP", example = "[4, 18]")
    val lockedTeeth: List<Int>? = null,

    @field:Schema(description = METADATA_DESCRIPTION)
    val metadata: Map<String, Any?>? = null
)
