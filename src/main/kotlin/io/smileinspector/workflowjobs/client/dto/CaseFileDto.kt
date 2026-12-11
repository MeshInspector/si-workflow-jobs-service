package io.smileinspector.workflowjobs.client.dto

import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class MeteredActionRequestDto(
    val action: String,
    val idempotencyKey: String
)

@Serdeable
data class JobEventDto(
    val event: String,
    val jobType: String,
    val jobId: String,
    val error: String? = null
)

@Serdeable
data class CaseDto(
    val accountUid: String
)

@Serdeable
data class CaseFilePathsDto(
    val filePaths: List<String>
)

@Serdeable
data class CaseFileUrlDto(
    val uid: String,
    val filePath: String,
    val url: String
)

@Serdeable
data class CaseUploadsCompleteDto(
    val uids: List<String>
)
