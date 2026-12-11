package io.smileinspector.workflowjobs.dto.segmentation

import com.fasterxml.jackson.annotation.JsonIgnore
import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.workflowjobs.dto.MAX_FILES_PER_JOB
import io.smileinspector.workflowjobs.dto.MAX_FILE_NAME_LENGTH
import io.smileinspector.workflowjobs.dto.MAX_REFERENCE_ID_LENGTH
import io.smileinspector.workflowjobs.dto.SAFE_FILE_NAME
import io.smileinspector.workflowjobs.dto.SAFE_FILE_PATH
import io.smileinspector.workflowjobs.dto.articulation.OCCLUSAL_DIRECTION_SIZE
import io.smileinspector.workflowjobs.dto.articulation.ROLE_LOWER
import io.smileinspector.workflowjobs.dto.articulation.ROLE_UPPER
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

@Serdeable
@Introspected
@Schema(
    description = "Registers a job for scans already stored in a case. Without `role` the files are one " +
        "scan; with `role` on every file each file is a jaw, segmented in the same job."
)
data class CreateSegmentationRequestDto(
    @field:NotBlank
    @field:Size(max = MAX_FILE_NAME_LENGTH)
    @field:Pattern(regexp = SAFE_FILE_NAME, message = "caseCode must not contain '..', slashes or control characters")
    @field:Schema(description = "Code of the case the files belong to. The result is written to the same case.")
    val caseCode: String,

    @field:Valid
    @field:NotEmpty(message = "files must not be empty")
    @field:Size(max = MAX_FILES_PER_JOB, message = "files must not contain more than $MAX_FILES_PER_JOB entries")
    val files: List<FileDto>,

    @field:Size(max = MAX_REFERENCE_ID_LENGTH)
    @field:Schema(description = "The caller's own id for this job")
    val referenceId: String? = null
) {
    @get:AssertTrue(message = "files must either all carry a role, each jaw once, or none of them")
    @get:JsonIgnore
    val rolesConsistent: Boolean
        get() {
            val roles = files.mapNotNull { it.role?.lowercase() }
            return roles.isEmpty() || (roles.size == files.size && roles.toSet().size == roles.size)
        }

    @get:AssertTrue(message = "files must not contain duplicate paths")
    @get:JsonIgnore
    val fileNamesUnique: Boolean
        get() = files.distinctBy { it.path ?: it.name }.size == files.size

    @Serdeable
    @Introspected
    data class FileDto(
        @field:Size(max = MAX_FILE_NAME_LENGTH)
        @field:Pattern(
            regexp = SAFE_FILE_PATH,
            message = "file path must not start with '/' or contain '..', backslashes or control characters"
        )
        @field:Schema(description = "A file already in the case, by its path there. Either this or `name`.")
        val path: String? = null,

        @field:Size(max = MAX_FILE_NAME_LENGTH)
        @field:Pattern(
            regexp = SAFE_FILE_NAME,
            message = "file name must not contain '..', slashes, backslashes or control characters"
        )
        @field:Schema(
            description = "A file to upload: create answers with its upload URL into the job's `input/` folder " +
                "in the case. Either this or `path`.",
            example = "upper.ctm"
        )
        val name: String? = null,

        @field:Size(max = MAX_REFERENCE_ID_LENGTH)
        @field:Schema(
            description = "The caller's own id for this file, so a result can be matched back to the " +
                "record it came from. Stored and echoed back, never interpreted."
        )
        val referenceId: String? = null,

        @field:Pattern(regexp = "(?i)$ROLE_UPPER|$ROLE_LOWER", message = "role must be '$ROLE_UPPER' or '$ROLE_LOWER'")
        @field:Schema(
            description = "Optional. Which jaw this scan is. Set on every file to segment both jaws in one job; " +
                "each jaw then answers with `<role>.ply`, `<role>.bin`, `<role>.json`.",
            allowableValues = [ROLE_UPPER, ROLE_LOWER]
        )
        val role: String? = null,

        @field:Size(min = OCCLUSAL_DIRECTION_SIZE, max = OCCLUSAL_DIRECTION_SIZE)
        @field:Schema(
            description = "Optional, only with `role`. The occlusal direction of this scan as `[x, y, z]`; " +
                "it beats `occlusal` in the start `metadata` for this scan."
        )
        val occlusalDirection: List<Double>? = null
    ) {
        @get:AssertTrue(message = "occlusalDirection needs a role")
        @get:JsonIgnore
        val isDirectionWithRole: Boolean
            get() = occlusalDirection == null || role != null

        @get:AssertTrue(message = "a file must have either a path or a name, not both")
        @get:JsonIgnore
        val isPathOrName: Boolean
            get() = (path == null) != (name == null) && !(path ?: name).isNullOrBlank()
    }
}
