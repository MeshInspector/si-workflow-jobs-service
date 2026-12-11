package io.smileinspector.workflowjobs.client.dto

import io.micronaut.core.annotation.Introspected
import io.micronaut.serde.annotation.Serdeable
import java.util.UUID

@Serdeable
@Introspected
data class PermissionsResponseDto(
    val userUid: UUID,
    val username: String,
    val accountUid: UUID,
    val permissions: List<Permission> = emptyList()
) {

    @Serdeable
    @Introspected
    data class Permission(
        val permissionCode: String? = null
    )
}
