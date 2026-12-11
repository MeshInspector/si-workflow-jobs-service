package io.smileinspector.workflowjobs.service

import io.github.oshai.kotlinlogging.KotlinLogging
import io.micronaut.context.annotation.Property
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.serde.ObjectMapper
import io.smileinspector.workflowjobs.auth.context.UserSecurityContext
import io.smileinspector.workflowjobs.auth.permission.Permission
import io.smileinspector.workflowjobs.client.CmsApiClient
import io.smileinspector.workflowjobs.client.dto.CaseFilePathsDto
import io.smileinspector.workflowjobs.client.dto.JobEventDto
import io.smileinspector.workflowjobs.client.dto.MeteredActionRequestDto
import io.smileinspector.workflowjobs.dto.JobCallbackDto
import io.smileinspector.workflowjobs.dto.JobCreatedResponseDto
import io.smileinspector.workflowjobs.dto.JobResponseDto
import io.smileinspector.workflowjobs.dto.OutputUrlsRequestDto
import io.smileinspector.workflowjobs.dto.OutputUrlsResponseDto
import io.smileinspector.workflowjobs.entity.JobFile
import io.smileinspector.workflowjobs.entity.WorkflowJob
import io.smileinspector.workflowjobs.exception.InvalidJobStateException
import io.smileinspector.workflowjobs.exception.JobConcurrentlyModifiedException
import io.smileinspector.workflowjobs.exception.JobNotFoundException
import io.smileinspector.workflowjobs.mapper.toInput
import io.smileinspector.workflowjobs.mapper.toOutput
import io.smileinspector.workflowjobs.mapper.toResponse
import io.smileinspector.workflowjobs.mapper.toUploadFiles
import io.smileinspector.workflowjobs.model.JobFileKind
import io.smileinspector.workflowjobs.model.JobStatus
import io.smileinspector.workflowjobs.model.JobType
import io.smileinspector.workflowjobs.model.META_CASE_CODE
import io.smileinspector.workflowjobs.model.META_TOKEN_PERMISSIONS
import io.smileinspector.workflowjobs.repository.JobFileRepository
import io.smileinspector.workflowjobs.repository.WorkflowJobRepository
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.toList
import java.time.Instant
import java.util.UUID

private val logger = KotlinLogging.logger {}

/** Max event size of an async Lambda call; the worker gets nothing else. */
private const val MAX_LAMBDA_EVENT_BYTES = 256 * 1024

const val POLLER_CHARGE = "charge"

private const val JOB_EVENT_STARTED = "STARTED"
private const val JOB_EVENT_FAILED = "FAILED"

// CMS refuses a longer error.
private const val MAX_HISTORY_ERROR_LENGTH = 1000

// Jobs no other poller watches, so the poller fails them once they are too old.
const val POLLER_TIMEOUT = "timeout"

const val REQUEST_FILE = "request.json"
const val RESULT_FOLDER = "result/"
const val INPUT_FOLDER = "input/"

@Singleton
open class WorkflowJobService(
    private val workflowJobRepository: WorkflowJobRepository,
    private val jobFileRepository: JobFileRepository,
    private val cmsApiClient: CmsApiClient,
    private val cmsCaseService: CmsCaseService,
    private val serviceTokenIssuer: ServiceTokenIssuer,
    private val userSecurityContext: UserSecurityContext,
    private val presignedUploader: PresignedUploader,
    private val lambdaInvoker: LambdaInvoker,
    private val objectMapper: ObjectMapper,
    @param:Property(name = "app.callback-base-url") private val callbackBaseUrl: String
) {

    class Dispatch(
        val meta: Map<String, String> = emptyMap(),
        val pollerName: String? = null,
        val send: (suspend () -> Unit)? = null
    )

    /** Path for an input uploaded through the job: the job's `input/` folder. */
    open fun uploadedInputPath(job: WorkflowJob, name: String) = inputFolder(job) + name

    /**
     * Inputs already in the case are checked and new uploads get upload URLs, both with the caller's token,
     * so a job only uses files the caller can access. An upload's uid is the input's uid; start marks it complete.
     */
    open suspend fun create(
        job: WorkflowJob,
        caseCode: String,
        inputs: List<JobFile>,
        bearerToken: String
    ): JobCreatedResponseDto {
        val (uploads, existing) = inputs.partition { it.path.startsWith(inputFolder(job)) }
        if (existing.isNotEmpty()) {
            cmsCaseService.downloadUrls(caseCode, existing.map { it.path }, bearerToken, skipMirror = false)
        }
        val slots = if (uploads.isEmpty()) {
            emptyList()
        } else {
            cmsCaseService.uploadUrls(caseCode, uploads.map { it.path }, bearerToken, skipMirror = false)
        }
        val slotUids = slots.associate { it.filePath to it.uid }
        val files = existing + uploads.map { it.copy(uid = slotUids.getValue(it.path)) }

        job.caseCode = caseCode
        job.pollerName = POLLER_TIMEOUT
        job.meta[META_TOKEN_PERMISSIONS] = callerPermissions(job.jobType).joinToString(",")

        workflowJobRepository.save(job)

        try {
            jobFileRepository.saveAll(files)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            revertCreate(job)
            throw exception
        }

        logger.info { "Created ${job.jobType.value} job ${job.uid} with ${files.size} files" }

        return JobCreatedResponseDto(job.uid, slots.toUploadFiles(inputFolder(job)))
    }

    private suspend fun revertCreate(job: WorkflowJob) {
        runCatching { workflowJobRepository.delete(job.accountUid, job.uid) }
            .onFailure { logger.warn(it) { "Could not remove job ${job.uid} after its files failed to save" } }
    }

    /** Download URLs by path. They expire in 15 minutes, so the worker must download the inputs soon. */
    open suspend fun inputUrls(job: WorkflowJob, inputs: List<JobFile>): Map<String, String> =
        cmsCaseService.downloadUrls(caseCode(job), inputs.map { it.path }, serviceToken(job), skipMirror = true)

    open suspend fun requireInputsExist(job: WorkflowJob, inputs: List<JobFile>) {
        inputUrls(job, inputs)
    }

    open fun lambdaDispatch(functionName: String, payload: Any, meta: Map<String, String> = emptyMap()): Dispatch {
        val event = serializeWithinBudget(payload)
        return Dispatch(meta, send = { lambdaInvoker.invokeAsync(functionName, event) })
    }

    open suspend fun startJob(
        accountUid: String,
        jobUid: String,
        jobType: JobType,
        request: Any,
        prepare: suspend (WorkflowJob, List<JobFile>) -> Dispatch
    ) {
        val job = requireOwnedJob(accountUid, jobUid, jobType)

        if (job.status != JobStatus.CREATED) {
            throw InvalidJobStateException("Job $jobUid has already been handled, status=${job.status.value}")
        }

        val inputs = jobFileRepository.findByJobUidAndKind(job.uid, JobFileKind.INPUT)
        // CMS does not check a completion: an input never uploaded fails later, when the worker downloads it.
        val uploaded = inputs.filter { it.path.startsWith(inputFolder(job)) }.map { it.uid }
        if (uploaded.isNotEmpty()) {
            cmsCaseService.completeUploads(caseCode(job), uploaded, serviceToken(job))
        }
        val dispatch = prepare(job, inputs)

        job.status = JobStatus.STARTED
        job.startedAt = Instant.now().toString()
        job.errorMessage = null
        job.pollerName = dispatch.pollerName ?: POLLER_TIMEOUT
        job.meta.putAll(dispatch.meta)
        workflowJobRepository.save(job)

        try {
            dispatch.send?.invoke()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            revertStart(job, dispatch.meta.keys, exception)
            throw exception
        }

        writeRequestFile(job, inputs, request)
        logToCaseHistory(job, JOB_EVENT_STARTED)
    }

    // Best effort: a CMS failure must not fail the job.
    private suspend fun logToCaseHistory(job: WorkflowJob, event: String, error: String? = null) {
        try {
            val response = cmsApiClient.logJobEvent(
                serviceToken(job),
                caseCode(job),
                JobEventDto(event, job.jobType.value, job.uid, error?.take(MAX_HISTORY_ERROR_LENGTH))
            )
            check(response.status != HttpStatus.NOT_FOUND) { "CMS answered 404" }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            logger.warn(exception) { "Could not log $event of job ${job.uid} to the case history" }
        }
    }

    private suspend fun revertStart(job: WorkflowJob, startMeta: Set<String>, cause: Exception) {
        val current = workflowJobRepository.findByAccountUidAndUid(job.accountUid, job.uid) ?: return
        if (current.status != JobStatus.STARTED) {
            return
        }

        logger.warn(cause) { "Could not start job ${job.uid}, putting it back to Created" }
        current.status = JobStatus.CREATED
        current.startedAt = null
        current.pollerName = POLLER_TIMEOUT
        current.meta.keys.removeAll(startMeta)

        try {
            workflowJobRepository.save(current)
        } catch (exception: JobConcurrentlyModifiedException) {
            // Best effort: the caller must see why the start failed, not why the revert failed.
            logger.warn(exception) { "Job ${job.uid} moved on before the failed start could be reverted" }
        }
    }

    // Written when the job starts and never fatal: CMS refuses to rewrite a file of a locked case.
    private suspend fun writeRequestFile(job: WorkflowJob, inputs: List<JobFile>, request: Any) {
        val path = jobFolder(job) + REQUEST_FILE
        try {
            val record = mapOf(
                "jobId" to job.uid,
                "jobType" to job.jobType.value,
                "inputs" to inputs.map {
                    mapOf(
                        "path" to it.path,
                        "role" to it.role,
                        "occlusalDirection" to it.occlusalDirection,
                        "referenceId" to it.referenceId
                    )
                },
                "request" to request,
                "meta" to job.meta
            )
            val token = serviceToken(job)
            val file = cmsCaseService.uploadUrls(caseCode(job), listOf(path), token, skipMirror = true).single()
            presignedUploader.put(file.url, objectMapper.writeValueAsBytes(record))
            cmsCaseService.completeUploads(caseCode(job), listOf(file.uid), token)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            logger.error(exception) { "Could not write $path of job ${job.uid}" }
        }
    }

    /**
     * The whole event must fit an async Lambda call, and `metadata` is the part the caller controls.
     * Checked before the job changes state, so a refused start has nothing to revert.
     */
    private fun serializeWithinBudget(payload: Any): String {
        val event = objectMapper.writeValueAsString(payload)
        val bytes = event.toByteArray(Charsets.UTF_8).size
        require(bytes <= MAX_LAMBDA_EVENT_BYTES) {
            "metadata too large: the worker's event is $bytes bytes, at most $MAX_LAMBDA_EVENT_BYTES fit"
        }
        return event
    }

    open suspend fun reserveOutputUrls(
        jobUid: String,
        jobType: JobType,
        request: OutputUrlsRequestDto
    ): OutputUrlsResponseDto {
        val job = requireJob(jobUid, jobType)
        if (job.status != JobStatus.STARTED) {
            throw InvalidJobStateException("Job $jobUid is ${job.status.value}, it cannot register output files")
        }

        val folder = jobFolder(job) + RESULT_FOLDER
        val files = cmsCaseService.uploadUrls(caseCode(job), request.filePaths.map { folder + it }, serviceToken(job), skipMirror = true)

        val registered = jobFileRepository.findByJobUidAndKind(job.uid, JobFileKind.OUTPUT).map { it.path }.toSet()
        // The uid of the case file: marking the upload complete needs it.
        val created = files.filterNot { it.filePath in registered }.map {
            JobFile.create(job.uid, job.accountUid, JobFileKind.OUTPUT, path = it.filePath).copy(uid = it.uid)
        }
        jobFileRepository.saveAll(created)

        logger.info {
            "Registered ${created.size} output files for job ${job.uid}, ${files.size - created.size} already known"
        }

        return OutputUrlsResponseDto(files.toUploadFiles(folder))
    }

    // A running job is polled often, so only a Completed job asks CMS for URLs.
    open suspend fun getJob(accountUid: String, jobUid: String, jobType: JobType, bearerToken: String): JobResponseDto {
        val job = requireOwnedJob(accountUid, jobUid, jobType)

        // One query for both kinds: findByJobUidAndKind reads the whole partition anyway.
        val (inputFiles, outputFiles) = jobFileRepository.findByJobUid(job.uid)
            .partition { it.kind == JobFileKind.INPUT }

        if (job.status != JobStatus.COMPLETED) {
            return job.toResponse(inputFiles.toInput(emptyMap()))
        }

        val paths = (inputFiles + outputFiles).map { it.path }
        val urls = try {
            cmsApiClient.downloadUrls(bearerToken, caseCode(job), CaseFilePathsDto(paths), skipMirror = false)
                ?.associate { it.filePath to it.url }
                .orEmpty()
        } catch (exception: HttpClientResponseException) {
            if (exception.status != HttpStatus.FORBIDDEN) throw exception
            emptyMap()
        }

        return job.toResponse(inputFiles.toInput(urls), outputFiles.toOutput(urls))
    }

    /** No files: a list would call CMS once per job; `getJob` returns them for one job. */
    open suspend fun findJobs(
        accountUid: String,
        caseCode: String,
        jobType: JobType,
        status: String?
    ): List<JobResponseDto> {
        val wanted = status?.let { JobStatus.fromValue(it) }
        return workflowJobRepository.findByAccount(accountUid, null, caseCode, null).toList()
            .filter { it.jobType == jobType && (wanted == null || it.status == wanted) }
            .map { it.toResponse() }
    }

    /** The case shows uploaded files only after they are marked complete, so do that before Completed. */
    open suspend fun handleCallback(jobUid: String, jobType: JobType, callback: JobCallbackDto) {
        val status = JobStatus.fromValue(callback.status)
        require(status == JobStatus.COMPLETED || status == JobStatus.FAILED) {
            "A callback may only report Completed or Failed, got ${status.value}"
        }

        val job = requireJob(jobUid, jobType)

        if (job.status != JobStatus.STARTED) {
            logger.info { "Job $jobUid is ${job.status.value}, ignoring callback" }
            return
        }

        if (status == JobStatus.COMPLETED) {
            val uids = jobFileRepository.findByJobUidAndKind(job.uid, JobFileKind.OUTPUT).map { it.uid }
            if (uids.isNotEmpty()) {
                try {
                    cmsCaseService.completeUploads(caseCode(job), uids, serviceToken(job))
                } catch (exception: IllegalArgumentException) {
                    logger.warn(exception) { "Could not mark the results of job ${job.uid} complete" }
                    fail(job, "The results could not be saved to the case: ${exception.message}")
                    return
                }
            }
        }
        finish(job, status, callback.error?.summary)
    }

    open suspend fun fail(job: WorkflowJob, error: String) = finish(job, JobStatus.FAILED, error)

    private suspend fun finish(job: WorkflowJob, status: JobStatus, error: String?) {
        job.status = status
        job.finishedAt = Instant.now().toString()
        job.errorMessage = error
        // A Completed job stays in the poller until it is charged, so a billing outage is retried.
        job.pollerName = if (status == JobStatus.COMPLETED) POLLER_CHARGE else null
        workflowJobRepository.save(job)

        logger.info { "Job ${job.uid} finished with status ${job.status.value}" }
        if (status == JobStatus.FAILED) {
            logToCaseHistory(job, JOB_EVENT_FAILED, error)
        }
    }

    open suspend fun charge(job: WorkflowJob) {
        val action = job.jobType.meteredAction
        try {
            val response = cmsApiClient.performMeteredAction(
                serviceToken(job),
                caseCode(job),
                MeteredActionRequestDto(action, chargeKey(job))
            )
            // The declarative client answers 404 with a response, not an exception.
            check(response.status != HttpStatus.NOT_FOUND) { "CMS answered 404 to the charge of job ${job.uid}" }
            logger.info { "Charged $action for job ${job.uid}" }
        } catch (exception: HttpClientResponseException) {
            // CMS answers a billing refusal (for example, no credits) with 502: a retry would not help.
            if (exception.status != HttpStatus.BAD_GATEWAY) throw exception
            logger.error(exception) {
                "Job ${job.uid} of account ${job.accountUid} is done but billing refused to charge it"
            }
        }
        job.pollerName = null
        workflowJobRepository.save(job)
    }

    open fun callbackUrl(job: WorkflowJob) = "${baseUrl()}/v1/${job.jobType.route}/${job.uid}/callback"

    open fun outputUrlsEndpoint(job: WorkflowJob) =
        "${baseUrl()}/v1/${job.jobType.route}/${job.uid}/output/presigned-urls"

    // Jobs created before the attribute have the case code in meta only.
    private fun caseCode(job: WorkflowJob) = job.caseCode ?: job.meta.getValue(META_CASE_CODE)

    private fun chargeKey(job: WorkflowJob) = "${job.jobType.meteredAction}:${job.uid}"

    private fun jobFolder(job: WorkflowJob) = "${job.jobType.route}/${job.uid}/"

    private fun inputFolder(job: WorkflowJob) = jobFolder(job) + INPUT_FOLDER

    private fun jobPermissions(jobType: JobType) = listOf(
        Permission.CMS_CASES_READ,
        Permission.CMS_CASES_WRITE,
        Permission.VIEW_ALL_ACCOUNT_CASES,
        jobType.permission
    )

    private fun callerPermissions(jobType: JobType): List<String> {
        if (userSecurityContext.hasRootPermission()) return jobPermissions(jobType) + Permission.ROOT_ADMIN
        return jobPermissions(jobType).filter { userSecurityContext.hasPermission(it) }
    }

    private suspend fun serviceToken(job: WorkflowJob) = serviceTokenIssuer.bearerFor(
        job,
        job.meta[META_TOKEN_PERMISSIONS]?.split(",") ?: jobPermissions(job.jobType)
    )

    /** The account is part of the primary key, so another account's job is just not found. */
    private suspend fun requireOwnedJob(accountUid: String, jobUid: String, jobType: JobType): WorkflowJob {
        requireUuid(jobUid)
        return workflowJobRepository.findByAccountUidAndUid(accountUid, jobUid)
            ?.takeIf { it.jobType == jobType }
            ?: throw JobNotFoundException("Job $jobUid not found")
    }

    open suspend fun requireJob(jobUid: String, jobType: JobType): WorkflowJob {
        requireUuid(jobUid)
        return workflowJobRepository.findOneByUid(jobUid)
            ?.takeIf { it.jobType == jobType }
            ?: throw JobNotFoundException("Job $jobUid not found")
    }

    private fun requireUuid(jobUid: String) {
        runCatching { UUID.fromString(jobUid) }
            .onFailure { throw JobNotFoundException("Job $jobUid not found") }
    }

    private fun baseUrl() = callbackBaseUrl.trimEnd('/')
}
