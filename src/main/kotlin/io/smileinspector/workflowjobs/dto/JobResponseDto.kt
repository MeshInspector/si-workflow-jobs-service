package io.smileinspector.workflowjobs.dto

import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Schema(
    description = "The state of a job, whatever its type. Files live in the job's case and are named by their " +
        "path there: `input` is what the caller registered, `output` is empty until the job reaches Completed. " +
        "Only then do files carry a `downloadUrl`, valid 15 minutes and null for a file the caller can no " +
        "longer read in the case. Start answers with no body, so this is the only place a fact about a running " +
        "job comes from."
)
data class JobResponseDto(
    val id: String,
    val status: String,

    @field:Schema(description = "The job's route: `segmentation`, `articulation` or `cbct-segmentation`.")
    val type: String,

    @field:Schema(description = "The user who created the job.")
    val userId: String,

    @field:Schema(description = "Echo of the `referenceId` the job was created with, if any.")
    val referenceId: String? = null,

    @field:Schema(description = "Why the job is Failed, as the worker reported it. Null for every other status.")
    val error: String? = null,

    @field:Schema(description = "ISO-8601. When the job was created.", example = "2026-08-14T09:15:00Z")
    val createdAt: String,

    @field:Schema(
        description = "ISO-8601. When the job was dispatched, so a client can apply its own timeout. " +
            "Null while the job is still Created.",
        example = "2026-08-14T09:15:30Z"
    )
    val startedAt: String? = null,

    @field:Schema(description = "ISO-8601. When the job reached Completed or Failed.", example = "2026-08-14T09:41:00Z")
    val finishedAt: String? = null,

    val input: List<InputDto> = emptyList(),
    val output: List<OutputDto> = emptyList()
) {
    @Serdeable
    data class InputDto(
        val id: String,

        @field:Schema(description = "The file's path in the case.")
        val name: String,

        @field:Schema(description = "Echo of the `referenceId` sent for this file, if any.")
        val referenceId: String? = null,

        val downloadUrl: String?
    )

    @Serdeable
    data class OutputDto(
        val id: String,

        @field:Schema(description = "The file's path in the case. Tell the entries apart by this.")
        val name: String,

        val downloadUrl: String?
    )
}
