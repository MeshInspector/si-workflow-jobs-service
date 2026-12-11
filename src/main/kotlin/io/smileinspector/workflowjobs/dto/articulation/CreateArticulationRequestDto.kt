package io.smileinspector.workflowjobs.dto.articulation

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

const val ROLE_UPPER = "upper"
const val ROLE_LOWER = "lower"

const val OCCLUSAL_DIRECTION_SIZE = 3

@Serdeable
@Introspected
@Schema(
    description = "Registers an articulation job for two scans already stored in a case. Exactly two " +
        "scans, one per jaw: which is which is what `role` says, and the job is refused without both."
)
data class CreateArticulationRequestDto(
    @field:NotBlank
    @field:Size(max = MAX_FILE_NAME_LENGTH)
    @field:Pattern(regexp = SAFE_FILE_NAME, message = "caseCode must not contain '..', slashes or control characters")
    @field:Schema(description = "Code of the case the files belong to. The result is written to the same case.")
    val caseCode: String,

    @field:Valid
    @field:Size(min = 2, max = 2, message = "files must contain exactly two entries, one per jaw")
    val files: List<FileDto>,

    @field:Size(max = MAX_REFERENCE_ID_LENGTH)
    @field:Schema(description = "The caller's own id for this job")
    val referenceId: String? = null
) {
    @get:AssertTrue(message = "files must carry one '$ROLE_UPPER' and one '$ROLE_LOWER' entry")
    @get:JsonIgnore
    val rolesCoverBothJaws: Boolean
        get() = files.map { it.role.lowercase() }.toSet() == setOf(ROLE_UPPER, ROLE_LOWER)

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

        @field:NotBlank(message = "role must not be blank")
        @field:Schema(description = "Which jaw this scan is", allowableValues = [ROLE_UPPER, ROLE_LOWER])
        val role: String,

        @field:Size(max = MAX_REFERENCE_ID_LENGTH)
        @field:Schema(description = "The caller's own id for this file. Stored and echoed back, never interpreted.")
        val referenceId: String? = null,

        @field:Size(min = OCCLUSAL_DIRECTION_SIZE, max = OCCLUSAL_DIRECTION_SIZE)
        @field:Schema(
            description = "Optional. The occlusal direction of this scan as `[x, y, z]`, in its own " +
                "coordinates, pointing towards the opposing jaw. Passed to the worker as it arrived; " +
                "a scan that states none has its direction estimated from the mesh."
        )
        val occlusalDirection: List<Double>? = null
    ) {
        @get:AssertTrue(message = "a file must have either a path or a name, not both")
        @get:JsonIgnore
        val isPathOrName: Boolean
            get() = (path == null) != (name == null) && !(path ?: name).isNullOrBlank()
    }
}
