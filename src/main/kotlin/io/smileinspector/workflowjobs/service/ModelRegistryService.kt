package io.smileinspector.workflowjobs.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.core.type.Argument
import io.micronaut.serde.ObjectMapper
import io.smileinspector.workflowjobs.exception.ModelNotFoundException
import io.smileinspector.workflowjobs.exception.RegistryUnavailableException
import io.smileinspector.workflowjobs.model.RegisteredModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import software.amazon.awssdk.services.ssm.SsmAsyncClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import java.time.Instant

private val logger = KotlinLogging.logger {}

const val SEGMENTATION_REGISTRY = "segmentation"
const val ARTICULATION_REGISTRY = "articulation"
const val FINAL_POSITION_REGISTRY = "final-position"

open class ModelRegistryService(
    private val ssmAsyncClient: SsmAsyncClient,
    private val objectMapper: ObjectMapper,
    private val parameterName: String,
    private val cacheTtlSeconds: Long,
    private val refreshRetrySeconds: Long
) {

    private data class CachedRegistry(val entries: List<RegisteredModel>, val expiresAt: Instant) {
        val expired: Boolean get() = Instant.now().isAfter(expiresAt)
    }

    private val refreshMutex = Mutex()

    @Volatile
    private var cache: CachedRegistry? = null

    open suspend fun listModels(): List<RegisteredModel> = entries()

    open suspend fun resolve(modelId: String): RegisteredModel = entries()
        .firstOrNull { it.modelId == modelId }
        ?: throw ModelNotFoundException("Unknown model id '$modelId'")

    open suspend fun defaultForType(type: String): RegisteredModel = defaultForTypeOrNull(type)
        ?: throw RegistryUnavailableException("Model registry declares no default model of type '$type'")

    /** Null if no default is set; still throws if the registry cannot be read. */
    open suspend fun defaultForTypeOrNull(type: String): RegisteredModel? = entries()
        .firstOrNull { it.type == type && it.default }

    private suspend fun entries(): List<RegisteredModel> {
        cache?.takeUnless { it.expired }?.let { return it.entries }

        return refreshMutex.withLock {
            val cached = cache
            cached?.takeUnless { it.expired }?.let { return@withLock it.entries }

            try {
                val fetched = fetch()
                cache = fetched
                fetched.entries
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                if (cached == null) {
                    throw RegistryUnavailableException("Cannot read model registry '$parameterName'", exception)
                }

                cache = cached.copy(expiresAt = Instant.now().plusSeconds(refreshRetrySeconds))
                logger.warn(exception) { "Model registry refresh failed, serving the cached copy for ${refreshRetrySeconds}s" }
                cached.entries
            }
        }
    }

    private suspend fun fetch(): CachedRegistry {
        val request = GetParameterRequest.builder().name(parameterName).build()
        val raw = ssmAsyncClient.getParameter(request).await().parameter().value()

        val models = objectMapper.readValue(raw, Argument.listOf(RegisteredModel::class.java))
        require(models.isNotEmpty()) { "Model registry '$parameterName' is empty" }

        warnOnAmbiguousDefaults(models)
        warnOnDuplicateIds(models)
        logger.info { "Loaded ${models.size} models from '$parameterName'" }

        return CachedRegistry(models, Instant.now().plusSeconds(cacheTtlSeconds))
    }

    private fun warnOnAmbiguousDefaults(models: List<RegisteredModel>) {
        models.groupBy { it.type }
            .filterValues { ofType -> ofType.count { it.default } != 1 }
            .forEach { (type, ofType) ->
                logger.warn {
                    "Model registry type '$type' has ${ofType.count { it.default }} default models, expected 1"
                }
            }
    }

    private fun warnOnDuplicateIds(models: List<RegisteredModel>) {
        models.groupingBy { it.modelId }.eachCount()
            .filterValues { it > 1 }
            .forEach { (modelId, count) ->
                logger.warn { "Model registry declares '$modelId' $count times, only the first is reachable" }
            }
    }
}
