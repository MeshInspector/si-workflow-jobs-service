package io.smileinspector.workflowjobs.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.smileinspector.workflowjobs.exception.ModelNotFoundException
import io.smileinspector.workflowjobs.exception.UnknownModelException
import io.smileinspector.workflowjobs.model.MODEL_TYPE_ARTICULATION
import io.smileinspector.workflowjobs.model.MODEL_TYPE_FINAL_POSITION
import io.smileinspector.workflowjobs.model.RegisteredModel
import jakarta.inject.Named
import jakarta.inject.Singleton

private val logger = KotlinLogging.logger {}

@Singleton
open class ModelResolver(
    @param:Named(SEGMENTATION_REGISTRY) private val segmentationRegistry: ModelRegistryService,
    @param:Named(ARTICULATION_REGISTRY) private val articulationRegistry: ModelRegistryService,
    @param:Named(FINAL_POSITION_REGISTRY) private val finalPositionRegistry: ModelRegistryService
) {

    open suspend fun resolve(modelId: String?, type: String): RegisteredModel {
        val registry = registryOf(type)
        if (modelId == null) {
            return registry.defaultForType(type)
        }

        return try {
            registry.resolve(modelId)
        } catch (exception: ModelNotFoundException) {
            throw UnknownModelException("Unknown $type model id '$modelId'", exception)
        }
    }

    open suspend fun resolveOptional(modelId: String?, type: String): RegisteredModel? {
        if (modelId != null) {
            return resolve(modelId, type)
        }

        val model = registryOf(type).defaultForTypeOrNull(type)
        if (model == null) {
            logger.info { "Model registry declares no default model of type '$type'" }
        }

        return model
    }

    private fun registryOf(type: String) = when (type) {
        MODEL_TYPE_ARTICULATION -> articulationRegistry
        MODEL_TYPE_FINAL_POSITION -> finalPositionRegistry
        else -> segmentationRegistry
    }
}
