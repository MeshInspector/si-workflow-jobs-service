package io.smileinspector.workflowjobs.dto.modelpreparation

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.workflowjobs.dto.MAX_FILE_NAME_LENGTH
import io.smileinspector.workflowjobs.dto.MAX_REFERENCE_ID_LENGTH
import io.smileinspector.workflowjobs.dto.SAFE_FILE_NAME
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

@Serdeable
@Introspected
@Schema(
    description = "Registers a model preparation job for a case. SmileInspector finds the jaw scans in the case " +
        "itself; a case it has prepared before is continued from its first step with work left."
)
data class CreateModelPreparationRequestDto(
    @field:NotBlank
    @field:Size(max = MAX_FILE_NAME_LENGTH)
    @field:Pattern(regexp = SAFE_FILE_NAME, message = "caseCode must not contain '..', slashes or control characters")
    @field:Schema(description = "Code of the case to prepare. The result is written to the same case.")
    val caseCode: String,

    @field:Size(max = MAX_REFERENCE_ID_LENGTH)
    @field:Schema(description = "The caller's own id for this job")
    val referenceId: String? = null
)
