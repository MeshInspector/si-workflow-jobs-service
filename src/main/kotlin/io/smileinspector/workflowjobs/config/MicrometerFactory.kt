package io.smileinspector.workflowjobs.config

import io.micrometer.core.instrument.MeterRegistry
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.context.annotation.Value
import io.micronaut.context.event.BeanCreatedEventListener
import jakarta.inject.Singleton

@Factory
class MicrometerFactory {

    private companion object {
        private const val METRIC_COMMON_TAG_SERVICE = "service"
        private const val METRIC_COMMON_TAG_ENV = "env"
        private const val METRIC_COMMON_TAG_HOST = "host"
    }

    @Singleton
    @Requires(beans = [MeterRegistry::class])
    fun meterRegistryConfigurer(
        @Value("\${app.metadata.service-name:workflow-jobs-api}") serviceName: String,
        @Value("\${app.metadata.environment:local}") environment: String,
        @Value("\${app.metadata.host:unknown-host}") host: String
    ): BeanCreatedEventListener<MeterRegistry> {
        return BeanCreatedEventListener { event ->
            val registry = event.bean
            registry.config()
                .commonTags(METRIC_COMMON_TAG_SERVICE, serviceName)
                .commonTags(METRIC_COMMON_TAG_ENV, environment)
                .commonTags(METRIC_COMMON_TAG_HOST, host)
            registry
        }
    }
}
