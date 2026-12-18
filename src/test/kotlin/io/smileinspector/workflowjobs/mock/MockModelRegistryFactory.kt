package io.smileinspector.workflowjobs.mock

import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Replaces
import io.mockk.coEvery
import io.mockk.mockk
import io.smileinspector.workflowjobs.config.ModelRegistryFactory
import io.smileinspector.workflowjobs.exception.ModelNotFoundException
import io.smileinspector.workflowjobs.exception.RegistryUnavailableException
import io.smileinspector.workflowjobs.model.RegisteredModel
import io.smileinspector.workflowjobs.service.ARTICULATION_REGISTRY
import io.smileinspector.workflowjobs.service.FINAL_POSITION_REGISTRY
import io.smileinspector.workflowjobs.service.ModelRegistryService
import io.smileinspector.workflowjobs.service.SEGMENTATION_REGISTRY
import jakarta.inject.Named
import jakarta.inject.Singleton

val TEST_MODELS = listOf(
    RegisteredModel(
        modelId = "stage1_occlusal_model_v1",
        type = "occlusal",
        name = "IOS Occlusal Segmentation v1",
        description = "Superseded occlusal model.",
        deprecated = true,
        default = false,
        lambdaFunctionName = "ml-ios-segmentation-test-stage1_occlusal_model_v1-lambda"
    ),
    RegisteredModel(
        modelId = "stage1_occlusal_model_v2",
        type = "occlusal",
        name = "IOS Occlusal Segmentation v2",
        description = "Occlusal renders 1024x1024.",
        default = true,
        lambdaFunctionName = "ml-ios-segmentation-test-stage1_occlusal_model_v2-lambda"
    ),
    RegisteredModel(
        modelId = "stage2_cylindrical_model_v2",
        type = "cylindrical",
        name = "IOS Cylindrical Segmentation v2",
        description = "Cylindrical unwrap 1280x320.",
        default = true,
        lambdaFunctionName = "ml-ios-segmentation-test-stage2_cylindrical_model_v2-lambda"
    )
)

/** No default on purpose: it tests the job type that can run without a model. */
val TEST_ARTICULATION_MODELS = listOf(
    RegisteredModel(
        modelId = "articulation_model_v1",
        type = "articulation",
        name = "IOS Jaw Articulation v1",
        description = "Corrects the coarse alignment of a jaw pair.",
        default = false,
        lambdaFunctionName = "ml-ios-articulation-test-articulation_model_v1-lambda"
    )
)

val TEST_FINAL_POSITION_MODELS = listOf(
    RegisteredModel(
        modelId = "pnnext_v2_aws",
        type = "final_position",
        name = "PNPP v2",
        description = "Kept for rollback.",
        deprecated = true,
        default = false,
        lambdaFunctionName = "ml-tooth-positioning-test-pnnext_v2_aws-lambda"
    ),
    RegisteredModel(
        modelId = "pnnext_v15_v2_aws",
        type = "final_position",
        name = "PNPP v15.2",
        description = "Tooth positioning with mirror augmentation.",
        default = true,
        lambdaFunctionName = "ml-tooth-positioning-test-pnnext_v15_v2_aws-lambda"
    )
)

@Factory
class MockModelRegistryFactory {

    @Singleton
    @Named(SEGMENTATION_REGISTRY)
    @Replaces(bean = ModelRegistryService::class, factory = ModelRegistryFactory::class, named = SEGMENTATION_REGISTRY)
    fun mockSegmentationRegistry(): ModelRegistryService = registryOf(TEST_MODELS)

    @Singleton
    @Named(ARTICULATION_REGISTRY)
    @Replaces(bean = ModelRegistryService::class, factory = ModelRegistryFactory::class, named = ARTICULATION_REGISTRY)
    fun mockArticulationRegistry(): ModelRegistryService = registryOf(TEST_ARTICULATION_MODELS)

    @Singleton
    @Named(FINAL_POSITION_REGISTRY)
    @Replaces(bean = ModelRegistryService::class, factory = ModelRegistryFactory::class, named = FINAL_POSITION_REGISTRY)
    fun mockFinalPositionRegistry(): ModelRegistryService = registryOf(TEST_FINAL_POSITION_MODELS)

    private fun registryOf(models: List<RegisteredModel>) = mockk<ModelRegistryService> {
        coEvery { listModels() } returns models

        coEvery { resolve(any()) } answers {
            val modelId = firstArg<String>()
            models.firstOrNull { it.modelId == modelId }
                ?: throw ModelNotFoundException("Unknown model id '$modelId'")
        }

        coEvery { defaultForTypeOrNull(any()) } answers {
            val type = firstArg<String>()
            models.firstOrNull { it.type == type && it.default }
        }

        coEvery { defaultForType(any()) } answers {
            val type = firstArg<String>()
            models.firstOrNull { it.type == type && it.default }
                ?: throw RegistryUnavailableException("Model registry declares no default model of type '$type'")
        }
    }
}
