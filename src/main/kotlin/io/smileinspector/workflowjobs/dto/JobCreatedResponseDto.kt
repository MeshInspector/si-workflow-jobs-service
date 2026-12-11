package io.smileinspector.workflowjobs.dto

import io.micronaut.serde.annotation.Serdeable
import io.smileinspector.workflowjobs.model.JobStatus
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Schema(description = "The job id, and one upload URL per file the caller named for upload")
data class JobCreatedResponseDto(
    val id: String,
    val files: List<UploadFileDto> = emptyList(),
    @field:Schema(
        description = "Created for a new job. A CBCT create that found the case's job for the same `referenceId` " +
            "answers with that job and its current status: start it only if it is still Created."
    )
    val status: String = JobStatus.CREATED.value
)
