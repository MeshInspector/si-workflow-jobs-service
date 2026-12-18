package io.smileinspector.workflowjobs.mock

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.mockk.coEvery
import io.mockk.mockk
import io.smileinspector.workflowjobs.auth.permission.Permission
import io.smileinspector.workflowjobs.client.UsersApiClient
import io.smileinspector.workflowjobs.client.dto.PermissionsResponseDto
import jakarta.inject.Singleton
import java.util.UUID

val TEST_USER_UID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
val TEST_ACCOUNT_UID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000002")
const val OTHER_ACCOUNT = "00000000-0000-0000-0000-0000000000aa"

/** `allow_ai_segmentation` plus case read and write, so articulation must answer 403. */
const val TEST_TOKEN = "test-token"

/** `allow_ai_segmentation` only, so a job on a case must answer 403. */
const val TEST_TOKEN_WITHOUT_CASES = "test-token-without-cases"

/** `allow_ai_articulation` plus case read and write, so segmentation must answer 403. */
const val TEST_ARTICULATION_TOKEN = "test-articulation-token"

/** `allow_model_preparation` and `allow_ai_segmentation` plus case read and write. */
const val TEST_MODEL_PREPARATION_TOKEN = "test-model-preparation-token"

/** `allow_ai_cbct_segmentation` plus case read and write. */
const val TEST_CBCT_TOKEN = "test-cbct-token"

/** `allow_ai_cbct_segmentation` only, so a job on a case must answer 403. */
const val TEST_CBCT_TOKEN_WITHOUT_CASES = "test-cbct-token-without-cases"

/** `allow_ai_final_position` plus case read and write. */
const val TEST_FINAL_POSITION_TOKEN = "test-final-position-token"

/** `root_admin` only: it reaches cases and jobs of every account. */
const val TEST_ROOT_TOKEN = "test-root-token"

/** Valid token with `account_admin` only, so every AI endpoint must answer 403. */
const val TEST_TOKEN_WITHOUT_PERMISSION = "test-token-without-permission"

private val PERMISSIONS_BY_TOKEN = mapOf(
    TEST_TOKEN to listOf(Permission.ALLOW_AI_SEGMENTATION, Permission.CMS_CASES_READ, Permission.CMS_CASES_WRITE),
    TEST_TOKEN_WITHOUT_CASES to listOf(Permission.ALLOW_AI_SEGMENTATION),
    TEST_ARTICULATION_TOKEN to listOf(
        Permission.ALLOW_AI_ARTICULATION,
        Permission.CMS_CASES_READ,
        Permission.CMS_CASES_WRITE
    ),
    TEST_MODEL_PREPARATION_TOKEN to listOf(
        Permission.ALLOW_MODEL_PREPARATION,
        Permission.ALLOW_AI_SEGMENTATION,
        Permission.CMS_CASES_READ,
        Permission.CMS_CASES_WRITE
    ),
    TEST_CBCT_TOKEN to listOf(
        Permission.ALLOW_AI_CBCT_SEGMENTATION,
        Permission.CMS_CASES_READ,
        Permission.CMS_CASES_WRITE
    ),
    TEST_CBCT_TOKEN_WITHOUT_CASES to listOf(Permission.ALLOW_AI_CBCT_SEGMENTATION),
    TEST_FINAL_POSITION_TOKEN to listOf(
        Permission.ALLOW_AI_FINAL_POSITION,
        Permission.CMS_CASES_READ,
        Permission.CMS_CASES_WRITE
    ),
    TEST_ROOT_TOKEN to listOf(Permission.ROOT_ADMIN),
    TEST_TOKEN_WITHOUT_PERMISSION to listOf(Permission.ACCOUNT_ADMIN)
)

@Factory
class MockUsersApiClientFactory {

    @Singleton
    @Replaces(UsersApiClient::class)
    fun mockUsersApiClient(): UsersApiClient = mockk<UsersApiClient> {
        coEvery { fetchPermissions(any()) } answers {
            val token = firstArg<String>().removePrefix("Bearer ")
            val permissions = PERMISSIONS_BY_TOKEN[token]
                ?: error("Unknown test token '$token'")

            PermissionsResponseDto(
                userUid = TEST_USER_UID,
                username = "testuser",
                accountUid = TEST_ACCOUNT_UID,
                permissions = permissions.map { PermissionsResponseDto.Permission(permissionCode = it) }
            )
        }
    }
}
