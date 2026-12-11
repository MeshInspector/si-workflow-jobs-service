package io.smileinspector.workflowjobs.dto.cbct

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

private val ARCHIVE_EXTENSIONS = listOf(".zip", ".rar")

@Serdeable
@Introspected
@Schema(description = "Registers a job for one CBCT archive, already in a case or uploaded through the job")
data class CreateCbctSegmentationRequestDto(
    @field:NotBlank
    @field:Size(max = MAX_FILE_NAME_LENGTH)
    @field:Pattern(regexp = SAFE_FILE_NAME, message = "caseCode must not contain '..', slashes or control characters")
    @field:Schema(description = "Code of the case the archive belongs to. The result is written to the same case.")
    val caseCode: String,

    @field:Valid
    @field:Size(min = 1, max = 1, message = "files must hold exactly one CBCT archive")
    @field:Schema(description = "One ZIP or RAR archive of the DICOM series")
    val files: List<FileDto>,

    @field:Size(max = MAX_REFERENCE_ID_LENGTH)
    @field:Schema(
        description = "The caller's own id for this job. If the case already has a job that is not Failed with " +
            "the same `referenceId` and the same archive `path`, create answers with that job instead of a new " +
            "one. An archive named for upload is never matched."
    )
    val referenceId: String? = null
) {
    @get:AssertTrue(message = "the CBCT archive must be a .zip or .rar")
    @get:JsonIgnore
    val isArchive: Boolean
        get() = files.all { file ->
            val fileName = (file.path ?: file.name).orEmpty().lowercase()
            ARCHIVE_EXTENSIONS.any { fileName.endsWith(it) }
        }

    @Serdeable
    @Introspected
    data class FileDto(
        @field:Size(max = MAX_FILE_NAME_LENGTH)
        @field:Pattern(
            regexp = SAFE_FILE_PATH,
            message = "file path must not start with '/' or contain '..', backslashes or control characters"
        )
        @field:Schema(description = "The archive already in the case, by its path there. Either this or `name`.")
        val path: String? = null,

        @field:Size(max = MAX_FILE_NAME_LENGTH)
        @field:Pattern(
            regexp = SAFE_FILE_NAME,
            message = "file name must not contain '..', slashes, backslashes or control characters"
        )
        @field:Schema(
            description = "The archive to upload: create answers with its upload URL into the job's `input/` " +
                "folder in the case. Either this or `path`.",
            example = "ct_data.zip"
        )
        val name: String? = null
    ) {
        @get:AssertTrue(message = "a file must have either a path or a name, not both")
        @get:JsonIgnore
        val isPathOrName: Boolean
            get() = (path == null) != (name == null) && !(path ?: name).isNullOrBlank()
    }
}
