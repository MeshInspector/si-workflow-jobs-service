package io.smileinspector.workflowjobs.dto.articulation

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
data class StartArticulationRequestDto(
    @field:Schema(
        description = "Overrides the articulation model, a `type: articulation` entry of " +
            "`GET /v1/articulation/models`. Defaults to the one that registry marks `default`; while " +
            "it declares none, the job runs without the network and answers with the coarse alignment."
    )
    val articulationModelId: String? = null,

    @field:Schema(
        description = "Overrides the occlusal segmentation model, asked once per jaw for its teeth. A " +
            "`type: occlusal` entry of the same `GET /v1/articulation/models`, which lists both ids " +
            "this request accepts. Defaults to the one marked `default` for that type."
    )
    val occlusalModelId: String? = null,

    @field:Schema(description = METADATA_DESCRIPTION)
    val metadata: Map<String, Any?>? = null
)
