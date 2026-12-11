package io.smileinspector.workflowjobs.config

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import jakarta.inject.Singleton

@Factory
@Requires(env = ["local", "test"])
class LocalMeterRegistryFactory {

    @Singleton
    @Requires(missingBeans = [MeterRegistry::class])
    fun meterRegistry(): MeterRegistry = SimpleMeterRegistry()
}
