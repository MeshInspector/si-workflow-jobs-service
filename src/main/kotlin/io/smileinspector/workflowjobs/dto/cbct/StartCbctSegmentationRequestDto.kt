package io.smileinspector.workflowjobs.dto.cbct

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Introspected
@Schema(description = "How to segment. Optional; omit the body entirely to use the defaults.")
data class StartCbctSegmentationRequestDto(
    @field:Schema(
        description = "Optional. Segmentation parameters, laid over the defaults key by key: `order_type` " +
            "(`stl_access` by default) and `metadata` (`no_combined_teeth`, `no_airway`, `no_mandible_nerve`, " +
            "`lang`). `guid` and `url` are set by this service and refused here. A value the segmentation " +
            "service refuses is 400. Stored with the job.",
        example = """{"order_type": "stl_ref_combo", "metadata": {"no_airway": true}}"""
    )
    val parameters: Map<String, Any?>? = null
)
