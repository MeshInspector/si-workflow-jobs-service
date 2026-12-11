package io.kotest.provided

import io.kotest.core.config.AbstractProjectConfig
import io.kotest.core.extensions.Extension
import io.kotest.core.spec.IsolationMode
import io.micronaut.test.extensions.kotest5.MicronautKotest5Extension
import io.smileinspector.workflowjobs.config.DynamoDbTestContainer

object ProjectConfig : AbstractProjectConfig() {

    override suspend fun beforeProject() {
        DynamoDbTestContainer().start()
    }

    override fun extensions() = listOf<Extension>(MicronautKotest5Extension)

    override val isolationMode = IsolationMode.SingleInstance
}
