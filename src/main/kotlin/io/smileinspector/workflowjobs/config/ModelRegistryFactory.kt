package io.smileinspector.workflowjobs.config

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Property
import io.micronaut.serde.ObjectMapper
import io.smileinspector.workflowjobs.service.ARTICULATION_REGISTRY
import io.smileinspector.workflowjobs.service.FINAL_POSITION_REGISTRY
import io.smileinspector.workflowjobs.service.ModelRegistryService
import io.smileinspector.workflowjobs.service.SEGMENTATION_REGISTRY
import jakarta.inject.Named
import jakarta.inject.Singleton
import software.amazon.awssdk.services.ssm.SsmAsyncClient

@Factory
class ModelRegistryFactory(
    private val ssmAsyncClient: SsmAsyncClient,
    private val objectMapper: ObjectMapper,
    @param:Property(name = "ml.registry.segmentation-parameter-name") private val segmentationParameter: String,
    @param:Property(name = "ml.registry.articulation-parameter-name") private val articulationParameter: String,
    @param:Property(name = "ml.registry.final-position-parameter-name") private val finalPositionParameter: String,
    @param:Property(name = "ml.registry.cache-ttl-seconds") private val cacheTtlSeconds: Long,
    @param:Property(name = "ml.registry.refresh-retry-seconds") private val refreshRetrySeconds: Long
) {

    @Singleton
    @Named(SEGMENTATION_REGISTRY)
    fun segmentationRegistry() = registryOf(segmentationParameter)

    @Singleton
    @Named(ARTICULATION_REGISTRY)
    fun articulationRegistry() = registryOf(articulationParameter)

    @Singleton
    @Named(FINAL_POSITION_REGISTRY)
    fun finalPositionRegistry() = registryOf(finalPositionParameter)

    private fun registryOf(parameterName: String) =
        ModelRegistryService(ssmAsyncClient, objectMapper, parameterName, cacheTtlSeconds, refreshRetrySeconds)
}
