package io.smileinspector.workflowjobs.client.dto

import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class ServiceTokenRequestDto(
    val accountUid: String,
    val userUid: String,
    val permissions: List<String>,
    val ttlSeconds: Long
)

@Serdeable
data class ServiceTokenDto(
    val token: String
)
