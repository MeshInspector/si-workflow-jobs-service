package io.smileinspector.workflowjobs.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Property
import io.micronaut.core.type.Argument
import io.micronaut.serde.ObjectMapper
import io.smileinspector.workflowjobs.client.FIELDS_SET_BY_SERVICE
import io.smileinspector.workflowjobs.client.DentalMeshClient
import io.smileinspector.workflowjobs.client.dto.DENTALMESH_FAILED
import io.smileinspector.workflowjobs.client.dto.DENTALMESH_IN_PROGRESS
import io.smileinspector.workflowjobs.client.dto.DENTALMESH_SUCCESS
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.cbct.CreateCbctSegmentationRequestDto
import io.smileinspector.workflowjobs.dto.cbct.StartCbctSegmentationRequestDto
import io.smileinspector.workflowjobs.entity.JobFile
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.exception.DentalMeshUnavailableException
import io.smileinspector.workflowjobs.model.CopierFile
import io.smileinspector.workflowjobs.model.CopierPayload
import io.smileinspector.workflowjobs.model.JobFileKind
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.model.META_COPY_ATTEMPTS
import io.smileinspector.workflowjobs.model.META_COPY_DISPATCHED_AT
import io.smileinspector.workflowjobs.model.META_DENTALMESH_REQUEST
import io.smileinspector.workflowjobs.model.META_DENTALMESH_RESULTS
import io.smileinspector.workflowjobs.model.META_NOT_FOUND_SINCE
import io.smileinspector.workflowjobs.model.META_SUBMITTED_AT
import io.smileinspector.workflowjobs.repository.JobFileRepository
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

private val logger = KotlinLogging.logger {}

const val POLLER_DENTALMESH = "dentalmesh"

private val DEFAULT_PARAMETERS = mapOf("order_type" to "stl_access")

private const val MAX_PARAMETERS_BYTES = 64 * 1024

@Singleton
open class CbctSegmentationJobService(
    private val workflowJobService: WorkflowJobService,
    private val workflowJobRepository: WorkflowJobRepository,
    private val jobFileRepository: JobFileRepository,
    private val dentalMeshClient: DentalMeshClient,
    private val lambdaInvoker: LambdaInvoker,
    private val objectMapper: ObjectMapper,
    @param:Property(name = "dentalmesh.copier-lambda-name") private val copierFunctionName: String,
    @param:Property(name = "dentalmesh.copy-timeout") private val copyTimeout: Duration,
    @param:Property(name = "dentalmesh.copy-attempts") private val copyAttempts: Int,
    @param:Property(name = "dentalmesh.not-found-grace") private val notFoundGrace: Duration,
    @param:Property(name = "dentalmesh.resubmit-after") private val resubmitAfter: Duration
) {

    open suspend fun create(
        accountUid: String,
        userUid: String,
        bearerToken: String,
        request: CreateCbctSegmentationRequestDto
    ): JobCreatedResponseDto {
        val file = request.files.single()
        val existing = findSameJob(accountUid, request.caseCode, request.referenceId, file.path)
        if (existing != null) {
            logger.info { "Case ${request.caseCode} already has job ${existing.uid} for ${request.referenceId}" }
            return JobCreatedResponseDto(existing.uid, status = existing.status.value)
        }

        val job = WorkflowJob.create(
            accountUid = accountUid,
            userUid = userUid,
            jobType = JobType.CBCT_SEGMENTATION,
            referenceId = request.referenceId
        )
        val path = file.path ?: workflowJobService.uploadedInputPath(job, file.name!!)
        val archive = JobFile.create(job.uid, accountUid, JobFileKind.INPUT, path = path)

        return workflowJobService.create(job, request.caseCode, listOf(archive), bearerToken)
    }

    private suspend fun findSameJob(accountUid: String, caseCode: String, referenceId: String?, path: String?) =
        if (referenceId == null || path == null) {
            null
        } else {
            workflowJobRepository.findByAccount(accountUid, null, caseCode, null).firstOrNull { job ->
                job.jobType == JobType.CBCT_SEGMENTATION &&
                    job.referenceId == referenceId &&
                    job.status != JobStatus.FAILED &&
                    jobFileRepository.findByJobUidAndKind(job.uid, JobFileKind.INPUT).singleOrNull()?.path == path
            }
        }

    open suspend fun start(accountUid: String, jobUid: String, request: StartCbctSegmentationRequestDto) {
        workflowJobService.startJob(accountUid, jobUid, JobType.CBCT_SEGMENTATION, request) { job, inputs ->
            val parameters = buildParameters(request)
            // The poller submits the archive later.
            workflowJobService.requireInputsExist(job, inputs)

            WorkflowJobService.Dispatch(
                meta = mapOf(META_DENTALMESH_REQUEST to objectMapper.writeValueAsString(parameters)),
                pollerName = POLLER_DENTALMESH
            )
        }
    }

    private fun buildParameters(request: StartCbctSegmentationRequestDto): Map<String, Any?> {
        val overrides = request.parameters.orEmpty()
        require(overrides.keys.none { it in FIELDS_SET_BY_SERVICE }) {
            "parameters must not set ${FIELDS_SET_BY_SERVICE.joinToString(" or ")}, this service does"
        }

        val parameters = DEFAULT_PARAMETERS + overrides
        val bytes = objectMapper.writeValueAsBytes(parameters).size
        require(bytes <= MAX_PARAMETERS_BYTES) {
            "parameters too large: $bytes bytes, at most $MAX_PARAMETERS_BYTES fit"
        }
        return parameters
    }

    open suspend fun sync(job: WorkflowJob, scope: CoroutineScope) {
        val dispatchedAt = job.meta[META_COPY_DISPATCHED_AT]
        if (dispatchedAt != null) {
            retryCopyAfterTimeout(job, Instant.parse(dispatchedAt))
            return
        }

        val task = dentalMeshClient.status(job.uid)
        if (task == null) {
            submitOrFail(job, scope)
            return
        }

        val wasNotFound = job.meta.remove(META_NOT_FOUND_SINCE) != null
        val alreadySaved = when (task.status) {
            DENTALMESH_SUCCESS -> {
                task.results
                    .takeIf { it.isNotEmpty() }
                    ?.let { startCopy(job, it, attempt = 1) }
                    ?: workflowJobService.fail(job, "Segmentation finished without a result")
                true
            }
            in DENTALMESH_FAILED -> {
                workflowJobService.fail(job, task.errorDescription?.ifBlank { null } ?: "Segmentation ${task.status}")
                true
            }
            in DENTALMESH_IN_PROGRESS -> false
            else -> {
                logger.warn { "DentalMesh answered an unknown status '${task.status}' for job ${job.uid}" }
                false
            }
        }
        if (wasNotFound && !alreadySaved) {
            workflowJobRepository.save(job)
        }
    }

    private suspend fun submitOrFail(job: WorkflowJob, scope: CoroutineScope) {
        val now = Instant.now()
        val notFoundSince = job.meta[META_NOT_FOUND_SINCE]
            ?.let(Instant::parse)
            ?.takeIf { it >= Instant.parse(job.startedAt) }

        if (notFoundSince != null && now >= notFoundSince + notFoundGrace) {
            workflowJobService.fail(job, "Segmentation could not be started, try again with a new job")
            return
        }
        // Do not submit again while an earlier submit may still run, on any instance.
        val submittedAt = job.meta[META_SUBMITTED_AT]?.let(Instant::parse)
        if (submittedAt != null && now < submittedAt + resubmitAfter) {
            return
        }

        if (submittedAt != null) {
            logger.warn { "DentalMesh has no task for job ${job.uid}, sending it again" }
        }
        if (notFoundSince == null) {
            job.meta[META_NOT_FOUND_SINCE] = now.toString()
        }
        job.meta[META_SUBMITTED_AT] = now.toString()
        workflowJobRepository.save(job)
        submitInBackground(job, scope)
    }

    // DentalMesh downloads the archive before it answers, so the poll does not wait for it.
    private fun submitInBackground(job: WorkflowJob, scope: CoroutineScope) {
        scope.launch {
            try {
                submit(job)
            } catch (exception: IllegalArgumentException) {
                failIfStarted(job, exception.message ?: "Segmentation could not be started, try again with a new job")
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                logger.warn(exception) { "Could not submit job ${job.uid} to DentalMesh, a later poll sends it again" }
            }
        }
    }

    // Get a new download URL each time: the old one may have expired.
    private suspend fun submit(job: WorkflowJob) {
        val inputs = jobFileRepository.findByJobUidAndKind(job.uid, JobFileKind.INPUT)
        val url = workflowJobService.inputUrls(job, inputs).values.single()
        val parameters = objectMapper.readValue(
            job.meta.getValue(META_DENTALMESH_REQUEST),
            Argument.mapOf(String::class.java, Any::class.java)
        )
        if (!dentalMeshClient.submit(job.uid, url, parameters) && dentalMeshClient.status(job.uid) == null) {
            throw DentalMeshUnavailableException("DentalMesh refused task ${job.uid} as a duplicate")
        }
    }

    private suspend fun failIfStarted(job: WorkflowJob, error: String) {
        val current = workflowJobRepository.findByAccountUidAndUid(job.accountUid, job.uid)
        if (current?.status == JobStatus.STARTED) {
            workflowJobService.fail(current, error)
        }
    }

    private suspend fun retryCopyAfterTimeout(job: WorkflowJob, dispatchedAt: Instant) {
        if (Instant.now() < dispatchedAt + copyTimeout) {
            return
        }

        val attempts = job.meta[META_COPY_ATTEMPTS]?.toInt() ?: 1
        if (attempts >= copyAttempts) {
            workflowJobService.fail(job, "Result copy did not finish after $attempts attempts")
            return
        }

        logger.warn { "Copier for job ${job.uid} has not called back since $dispatchedAt, sending it again" }
        val results = objectMapper.readValue(
            job.meta.getValue(META_DENTALMESH_RESULTS),
            Argument.mapOf(String::class.java, String::class.java)
        )
        startCopy(job, results, attempts + 1)
    }

    // Invoke before save: a failed save gives a harmless second copy, the other order may give no copy.
    private suspend fun startCopy(job: WorkflowJob, results: Map<String, String>, attempt: Int) {
        val payload = CopierPayload(
            jobUid = job.uid,
            callbackUrl = workflowJobService.callbackUrl(job),
            outputPresignedUrlsUrl = workflowJobService.outputUrlsEndpoint(job),
            files = results.map { (name, url) -> CopierFile(name, url) }
        )
        lambdaInvoker.invokeAsync(copierFunctionName, objectMapper.writeValueAsString(payload))

        job.meta[META_DENTALMESH_RESULTS] = objectMapper.writeValueAsString(results)
        job.meta[META_COPY_DISPATCHED_AT] = Instant.now().toString()
        job.meta[META_COPY_ATTEMPTS] = attempt.toString()
        workflowJobRepository.save(job)
    }
}
