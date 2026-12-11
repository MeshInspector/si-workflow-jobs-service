package io.smileinspector.workflowjobs.auth.context

import io.micronaut.security.utils.SecurityService
import io.smileinspector.workflowjobs.auth.permission.Permission
import jakarta.inject.Singleton
import java.util.UUID

const val USER_UID_ATTR = "userUid"
const val ACCOUNT_UID_ATTR = "accountUid"

@Singleton
open class UserSecurityContext(private val securityService: SecurityService) {

    open fun getCurrentUserUid(): UUID = attribute(USER_UID_ATTR) as UUID

    open fun getAccountUid(): UUID = attribute(ACCOUNT_UID_ATTR) as UUID

    open fun hasPermission(permission: String): Boolean = permission in authentication().roles

    open fun hasRootPermission(): Boolean = hasPermission(Permission.ROOT_ADMIN)

    open fun permissions(): List<String> = authentication().roles.toList()

    private fun authentication() = securityService.authentication.orElseThrow {
        IllegalStateException("User is not authenticated")
    }

    private fun attribute(name: String): Any = authentication().attributes[name]
        ?: throw IllegalStateException("Authentication attribute '$name' is missing")
}
