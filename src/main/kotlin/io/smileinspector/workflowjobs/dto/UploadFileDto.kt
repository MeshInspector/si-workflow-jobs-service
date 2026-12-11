package io.smileinspector.workflowjobs.dto

import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
data class UploadFileDto(
    val id: String,
    val name: String,

    @field:Schema(description = "Presigned PUT into the case, valid 15 minutes: upload right after asking.")
    val uploadUrl: String
)
