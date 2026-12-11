package io.smileinspector.workflowjobs.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size

@Serdeable
@Introspected
@Schema(description = "Output files the worker is about to write")
data class OutputUrlsRequestDto(
    @field:NotEmpty(message = "filePaths must not be empty")
    @field:Size(max = MAX_FILES_PER_JOB, message = "filePaths must not contain more than $MAX_FILES_PER_JOB entries")
    val filePaths: List<String>
) {
    @get:AssertTrue(message = "file path must not be blank, contain '..', a backslash or control characters")
    @get:JsonIgnore
    val filePathsSafe: Boolean
        get() = filePaths.all { it.isSafeFilePath() }

    @get:AssertTrue(message = "filePaths must not contain duplicates")
    @get:JsonIgnore
    val filePathsUnique: Boolean
        get() = filePaths.distinct().size == filePaths.size
}
