package io.smileinspector.workflowjobs.model

import io.micronaut.serde.annotation.Serdeable
import io.micronaut.serde.config.naming.SnakeCaseStrategy

@Serdeable(naming = SnakeCaseStrategy::class)
data class CopierPayload(
    val jobUid: String,
    val callbackUrl: String,
    val outputPresignedUrlsUrl: String,
    val files: List<CopierFile>
)

@Serdeable(naming = SnakeCaseStrategy::class)
data class CopierFile(
    val name: String,
    val downloadUrl: String
)
