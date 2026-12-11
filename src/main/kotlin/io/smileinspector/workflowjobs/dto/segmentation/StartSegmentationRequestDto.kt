package io.smileinspector.workflowjobs.dto.segmentation

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.workflowjobs.dto.METADATA_DESCRIPTION
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Introspected
@Schema(
    description = "Which models to run, and what to tell the worker. All optional; omit the body entirely " +
        "to use the defaults."
)
data class StartSegmentationRequestDto(
    @field:Schema(
        description = "Overrides the occlusal model. Defaults to the one marked `default` for that " +
            "type in `GET /v1/segmentation/models`."
    )
    val occlusalModelId: String? = null,

    @field:Schema(
        description = "Overrides the cylindrical model. Defaults to the one marked `default` for that " +
            "type in `GET /v1/segmentation/models`."
    )
    val cylindricalModelId: String? = null,

    @field:Schema(description = METADATA_DESCRIPTION)
    val metadata: Map<String, Any?>? = null
)
