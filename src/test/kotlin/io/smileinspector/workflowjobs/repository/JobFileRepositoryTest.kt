package io.smileinspector.workflowjobs.repository

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.micronaut.context.env.Environment
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.smileinspector.workflowjobs.entity.JobFile
import io.smileinspector.workflowjobs.model.JobFileKind
import io.smileinspector.workflowjobs.util.newUid

@MicronautTest(transactional = false, environments = [Environment.TEST])
class JobFileRepositoryTest(private val repository: JobFileRepository) : StringSpec() {

    private fun file(jobUid: String, kind: JobFileKind, path: String) = JobFile.create(
        jobUid = jobUid,
        accountUid = "account-1",
        kind = kind,
        path = path
    )

    init {
        "returns the files of a job in the order they were created" {
            val jobUid = newUid().toString()
            val names = (1..30).map { "file-$it.ply" }

            repository.saveAll(names.map { file(jobUid, JobFileKind.INPUT, it) })

            repository.findByJobUid(jobUid).map { it.path } shouldBe names
        }

        "keeps the files of different jobs apart" {
            val first = newUid().toString()
            val second = newUid().toString()

            repository.saveAll(listOf(file(first, JobFileKind.INPUT, "a.ply")))
            repository.saveAll(listOf(file(second, JobFileKind.INPUT, "b.ply")))

            repository.findByJobUid(first).map { it.path } shouldBe listOf("a.ply")
            repository.findByJobUid(second).map { it.path } shouldBe listOf("b.ply")
        }

        "filters by kind" {
            val jobUid = newUid().toString()

            repository.saveAll(
                listOf(
                    file(jobUid, JobFileKind.INPUT, "upper.ply"),
                    file(jobUid, JobFileKind.OUTPUT, "labels.bin")
                )
            )

            repository.findByJobUidAndKind(jobUid, JobFileKind.INPUT).map { it.path } shouldBe listOf("upper.ply")
            repository.findByJobUidAndKind(jobUid, JobFileKind.OUTPUT).map { it.path } shouldBe listOf("labels.bin")
        }

        "returns nothing for an unknown job" {
            repository.findByJobUid(newUid().toString()).shouldBeEmpty()
        }
    }
}
