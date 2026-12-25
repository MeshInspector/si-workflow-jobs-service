package io.smileinspector.workflowjobs.dto.modelpreparation

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.workflowjobs.dto.MAX_FILE_NAME_LENGTH
import io.smileinspector.workflowjobs.dto.MAX_REFERENCE_ID_LENGTH
import io.smileinspector.workflowjobs.dto.SAFE_FILE_NAME
import io.smileinspector.workflowjobs.model.WorkflowStep
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

@Serdeable
@Introspected
@Schema(
    description = "Creates and starts a model preparation job for a case. SmileInspector finds the jaw scans in " +
        "the case itself; a case it has prepared before is continued from its first step with work left."
)
data class CreateModelPreparationRequestDto(
    @field:NotBlank
    @field:Size(max = MAX_FILE_NAME_LENGTH)
    @field:Pattern(regexp = SAFE_FILE_NAME, message = "caseCode must not contain '..', slashes or control characters")
    @field:Schema(description = "Code of the case to prepare. The result is written to the same case.")
    val caseCode: String,

    @field:Size(max = MAX_REFERENCE_ID_LENGTH)
    @field:Schema(description = "The caller's own id for this job")
    val referenceId: String? = null,

    @field:Schema(
        description = "Optional. SmileInspector case parameters, handed over as they arrived into its task.json, " +
            "where they override the task field by field: `caseName`, `patientFirstName`, `patientLastName` and " +
            "`config`, a layer of its configuration. A new parameter of SmileInspector needs no change in this API; " +
            "a field SmileInspector does not read is listed under `unknown_fields` of the job's `output.json`.",
        example = """{"caseName": "demo", "config": {"technical.GlobalOcclusalDirection": [0, 1, 0]}}"""
    )
    val metadata: Map<String, Any?>? = null,

    @field:Schema(
        description = "Optional. The last workflow step SmileInspector runs: the last of `steps` when they are " +
            "given, else `MatchTeeth`. Without `steps` the run takes the account's " +
            "`technical.Workflow.FastForward.Enabled` list up to this step; with them it must be one of them.",
        example = "FinalPos"
    )
    val stopAfter: WorkflowStep? = null,

    @field:Schema(
        description = "Optional. The only workflow steps SmileInspector runs, instead of the account's list. " +
            "Their order does not matter: a run takes them in the order of this enum. A step left out is not run.",
        example = """["Segmentation", "MatchTeeth", "FinalPos"]"""
    )
    val steps: List<WorkflowStep>? = null
)
