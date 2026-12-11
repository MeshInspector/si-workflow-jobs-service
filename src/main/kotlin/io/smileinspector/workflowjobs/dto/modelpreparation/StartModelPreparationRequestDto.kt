package io.smileinspector.workflowjobs.dto.modelpreparation

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Introspected
@Schema(description = "What to tell SmileInspector. Optional; omit the body entirely to run the defaults.")
data class StartModelPreparationRequestDto(
    @field:Schema(
        description = "Optional. SmileInspector case parameters, handed over as they arrived into its task.json, " +
            "where they override the task field by field: `caseName`, `patientFirstName`, `patientLastName` and " +
            "`config`, a layer of its configuration. A new parameter of SmileInspector needs no change in this API; " +
            "a field SmileInspector does not read is listed under `unknown_fields` of the job's `output.json`.",
        example = """{"caseName": "demo", "config": {"technical.GlobalOcclusalDirection": [0, 1, 0]}}"""
    )
    val metadata: Map<String, Any?>? = null
)
