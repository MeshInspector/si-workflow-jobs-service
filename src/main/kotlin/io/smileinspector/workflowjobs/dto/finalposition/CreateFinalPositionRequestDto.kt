package io.smileinspector.workflowjobs.dto.finalposition

import com.fasterxml.jackson.annotation.JsonIgnore
import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.workflowjobs.dto.MAX_FILE_NAME_LENGTH
import io.smileinspector.workflowjobs.dto.MAX_REFERENCE_ID_LENGTH
import io.smileinspector.workflowjobs.dto.SAFE_FILE_NAME
import io.smileinspector.workflowjobs.dto.SAFE_FILE_PATH
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

@Serdeable
@Introspected
@Schema(
    description = "Registers a job for one ZIP — `bases.json` and a `Crown_<tooth>.xyz` of 1024 points per " +
        "tooth — already in a case or uploaded through the job"
)
data class CreateFinalPositionRequestDto(
    @field:NotBlank
    @field:Size(max = MAX_FILE_NAME_LENGTH)
    @field:Pattern(regexp = SAFE_FILE_NAME, message = "caseCode must not contain '..', slashes or control characters")
    @field:Schema(description = "Code of the case the ZIP belongs to. The result is written to the same case.")
    val caseCode: String,

    @field:Valid
    @field:Size(min = 1, max = 1, message = "files must hold exactly one .zip archive")
    val files: List<FileDto>,

    @field:Size(max = MAX_REFERENCE_ID_LENGTH)
    @field:Schema(description = "The caller's own id for this job")
    val referenceId: String? = null
) {
    @get:AssertTrue(message = "files must hold exactly one .zip archive")
    @get:JsonIgnore
    val isZip: Boolean
        get() = files.all { (it.path ?: it.name).orEmpty().lowercase().endsWith(".zip") }

    @Serdeable
    @Introspected
    data class FileDto(
        @field:Size(max = MAX_FILE_NAME_LENGTH)
        @field:Pattern(
            regexp = SAFE_FILE_PATH,
            message = "file path must not start with '/' or contain '..', backslashes or control characters"
        )
        @field:Schema(description = "The ZIP already in the case, by its path there. Either this or `name`.")
        val path: String? = null,

        @field:Size(max = MAX_FILE_NAME_LENGTH)
        @field:Pattern(
            regexp = SAFE_FILE_NAME,
            message = "file name must not contain '..', slashes, backslashes or control characters"
        )
        @field:Schema(
            description = "The ZIP to upload: create answers with its upload URL into the job's `input/` folder " +
                "in the case. Either this or `path`.",
            example = "case.zip"
        )
        val name: String? = null,

        @field:Size(max = MAX_REFERENCE_ID_LENGTH)
        @field:Schema(description = "The caller's own id for this file, echoed back on the job's input")
        val referenceId: String? = null
    ) {
        @get:AssertTrue(message = "a file must have either a path or a name, not both")
        @get:JsonIgnore
        val isPathOrName: Boolean
            get() = (path == null) != (name == null) && !(path ?: name).isNullOrBlank()
    }
}
