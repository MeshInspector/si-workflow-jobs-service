package io.smileinspector.workflowjobs.model

enum class JobStatus(val value: String) {
    CREATED("Created"),
    STARTED("Started"),
    COMPLETED("Completed"),
    FAILED("Failed");

    companion object {
        fun fromValue(value: String): JobStatus = entries.firstOrNull { it.value.equals(value, ignoreCase = true) }
            ?: entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
            ?: throw IllegalArgumentException("Unknown job status '$value'")
    }
}
