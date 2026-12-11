package io.smileinspector.workflowjobs.client.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable

const val DENTALMESH_SUCCESS = "success"
val DENTALMESH_FAILED = setOf("error", "error_uploading", "aborted")
val DENTALMESH_IN_PROGRESS = setOf("pending", "running", "uploading")

@Serdeable
data class DentalMeshTaskDto(
    val status: String,

    @JsonProperty("error_description")
    val errorDescription: String? = null,

    @JsonProperty("stl_url")
    val stlUrl: String? = null,

    @JsonProperty("ref_url")
    val reportUrl: String? = null,

    @JsonProperty("ref_images_url")
    val reformatsUrl: String? = null
) {
    @get:JsonIgnore
    val results: Map<String, String>
        get() = listOfNotNull(
            stlUrl?.let { "stl" to it },
            reportUrl?.let { "report" to it },
            reformatsUrl?.let { "reformats" to it }
        ).toMap()
}
