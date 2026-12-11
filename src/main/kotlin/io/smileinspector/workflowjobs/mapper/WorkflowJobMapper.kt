package io.smileinspector.workflowjobs.mapper

import io.smileinspector.workflowjobs.dto.JobResponseDto
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.model.JobStatus

fun WorkflowJob.toResponse(
    input: List<JobResponseDto.InputDto> = emptyList(),
    output: List<JobResponseDto.OutputDto> = emptyList()
) = JobResponseDto(
    id = uid,
    status = status.value,
    type = jobType.route,
    userId = userUid,
    referenceId = referenceId,
    error = errorMessage.takeIf { status == JobStatus.FAILED },
    createdAt = createdAt,
    startedAt = startedAt,
    finishedAt = finishedAt,
    input = input,
    output = output
)
