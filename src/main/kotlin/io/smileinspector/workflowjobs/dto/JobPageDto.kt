package io.smileinspector.workflowjobs.dto

import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
data class JobPageDto(
    @field:Schema(description = "Newest first. Entries carry no files: read a job by its own route for them.")
    val jobs: List<JobResponseDto>,

    @field:Schema(description = "Pass as `cursor` for the next page. Null on the last page.")
    val nextCursor: String?
)
