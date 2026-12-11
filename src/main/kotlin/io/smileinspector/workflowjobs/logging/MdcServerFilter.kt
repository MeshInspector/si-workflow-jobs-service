package io.smileinspector.workflowjobs.logging

import io.micronaut.context.annotation.Value
import io.micronaut.context.propagation.slf4j.MdcPropagationContext
import io.micronaut.core.propagation.MutablePropagatedContext
import io.micronaut.http.HttpRequest
import io.micronaut.http.annotation.RequestFilter
import io.micronaut.http.annotation.ServerFilter
import io.micronaut.security.utils.SecurityService
import io.smileinspector.workflowjobs.auth.context.USER_UID_ATTR
import jakarta.inject.Singleton
import java.util.UUID

@Singleton
@ServerFilter("/**")
class MdcServerFilter(
    private val securityService: SecurityService,
    @param:Value("\${app.metadata.service-name}") private val serviceName: String,
    @param:Value("\${app.metadata.service-version}") private val serviceVersion: String,
    @param:Value("\${app.metadata.environment}") private val environment: String,
    @param:Value("\${app.metadata.host}") private val host: String
) {

    private companion object {
        private const val KEY_TRACE_ID = "trace.id"
        private const val KEY_SPAN_ID = "span.id"
        private const val KEY_USER_UID = "user.uid"
        private const val KEY_HOST = "host"
        private const val KEY_SERVICE_NAME = "service.name"
        private const val KEY_SERVICE_VERSION = "service.version"
        private const val KEY_ENVIRONMENT = "environment"
        private const val HEADER_TRACE_ID = "x-trace-id"
        private const val HEADER_SPAN_ID = "x-span-id"
    }

    @RequestFilter
    fun putUserMdc(
        request: HttpRequest<*>,
        propagatedContext: MutablePropagatedContext
    ) {
        val auth = securityService.authentication.orElse(null)
        val uid = auth?.attributes?.get(USER_UID_ATTR)?.toString() ?: "Unknown"
        val traceId = request.headers[HEADER_TRACE_ID] ?: UUID.randomUUID().toString()
        val spanId = request.headers[HEADER_SPAN_ID] ?: UUID.randomUUID().toString()

        val mdcMap = mutableMapOf(
            KEY_TRACE_ID to traceId,
            KEY_SPAN_ID to spanId,
            KEY_USER_UID to uid,
            KEY_HOST to host,
            KEY_ENVIRONMENT to environment,
            KEY_SERVICE_NAME to serviceName,
            KEY_SERVICE_VERSION to serviceVersion
        )
        propagatedContext.add(MdcPropagationContext(mdcMap))
    }
}
