package io.smileinspector.workflowjobs.dto

import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Schema(description = "One upload URL per requested output path")
data class OutputUrlsResponseDto(
    val files: List<UploadFileDto>
)
