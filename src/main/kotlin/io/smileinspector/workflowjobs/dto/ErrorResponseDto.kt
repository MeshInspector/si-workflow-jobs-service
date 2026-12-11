package io.smileinspector.workflowjobs.dto

import io.micronaut.serde.annotation.Serdeable
import java.time.Instant

@Serdeable
data class ErrorResponseDto(
    val status: Int,
    val error: String,
    val message: String,
    val path: String,
    val timestamp: String = Instant.now().toString()
)
