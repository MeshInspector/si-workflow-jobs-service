package io.smileinspector.workflowjobs.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema

@Serdeable
@Introspected
@Schema(description = "Completion callback posted by the geom Lambda. The job is addressed by path.")
data class JobCallbackDto(
    @field:Schema(description = "Completed or Failed", example = "Completed")
    val status: String,

    @field:Schema(description = "Why the job failed. Same envelope the model workers answer with.")
    val error: ErrorDto? = null
) {
    @Serdeable
    @Introspected
    data class ErrorDto(
        val type: String? = null,
        val message: String? = null
    ) {
        @get:JsonIgnore
        val summary: String?
            get() = listOfNotNull(type, message).joinToString(": ").ifBlank { null }
    }
}
