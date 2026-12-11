package io.smileinspector.workflowjobs.service

import io.micronaut.context.annotation.Property
import io.micronaut.serde.ObjectMapper
import io.smileinspector.workflowjobs.client.dto.ServiceTokenDto
import io.smileinspector.workflowjobs.client.dto.ServiceTokenRequestDto
import io.smileinspector.workflowjobs.entity.WorkflowJob
import jakarta.inject.Singleton

private const val TOKEN_TTL_SECONDS = 300L

@Singleton
open class ServiceTokenIssuer(
    private val lambdaInvoker: LambdaInvoker,
    private val objectMapper: ObjectMapper,
    @param:Property(name = "token-service.issuer-lambda-name") private val issuerLambdaName: String
) {

    open suspend fun bearerFor(job: WorkflowJob, permissions: List<String>): String =
        "Bearer ${tokenFor(job, permissions, TOKEN_TTL_SECONDS)}"

    open suspend fun tokenFor(job: WorkflowJob, permissions: List<String>, ttlSeconds: Long): String {
        val request = ServiceTokenRequestDto(job.accountUid, job.userUid, permissions, ttlSeconds)
        val answer = lambdaInvoker.invokeSync(issuerLambdaName, objectMapper.writeValueAsString(request))
        return objectMapper.readValue(answer, ServiceTokenDto::class.java).token
    }
}
