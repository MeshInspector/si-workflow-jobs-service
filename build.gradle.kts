plugins {
    id("org.jetbrains.kotlin.jvm") version "2.1.10"
    id("org.jetbrains.kotlin.plugin.allopen") version "2.1.10"
    id("com.google.devtools.ksp") version "2.1.10-1.0.29"
    id("io.micronaut.application") version "4.6.2"
    id("com.gradleup.shadow") version "8.3.7"
    id("io.micronaut.aot") version "4.6.2"
}

version = "1.0.0"
group = "io.smileinspector.workflowjobs"

val kotestVersion = project.properties["kotest.version"]
val testcontainersVersion = project.properties["testcontainers.version"]
val mockkVersion = project.properties["mockk.version"]
val kotlinLoggingVersion = project.properties["kotlinLogging.version"]
val jugVersion = project.properties["jug.version"]
val logstashLogbackEncoderVersion = project.properties["logstashLogbackEncoderVersion"]

repositories {
    mavenCentral()
}

dependencies {
    ksp("io.micronaut:micronaut-http-validation")
    ksp("io.micronaut.openapi:micronaut-openapi")
    ksp("io.micronaut.security:micronaut-security-annotations")
    ksp("io.micronaut.serde:micronaut-serde-processor")
    ksp("io.micronaut.validation:micronaut-validation-processor")
    compileOnly("io.micronaut.openapi:micronaut-openapi-annotations")

    implementation("io.micronaut:micronaut-context-propagation")
    implementation("io.micronaut:micronaut-http-client")
    implementation("io.micronaut:micronaut-retry")
    implementation("io.micronaut.kotlin:micronaut-kotlin-runtime")
    implementation("io.micronaut.micrometer:micronaut-micrometer-core")
    implementation("io.micronaut.micrometer:micronaut-micrometer-registry-new-relic-telemetry")
    implementation("io.micronaut.security:micronaut-security")
    implementation("io.micronaut.serde:micronaut-serde-jackson")
    implementation("io.micronaut.validation:micronaut-validation")

    implementation("software.amazon.awssdk:dynamodb")
    implementation("software.amazon.awssdk:dynamodb-enhanced")
    implementation("software.amazon.awssdk:lambda")
    implementation("software.amazon.awssdk:ssm")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactive")
    implementation("com.fasterxml.uuid:java-uuid-generator:${jugVersion}")
    implementation("io.github.oshai:kotlin-logging-jvm:${kotlinLoggingVersion}")
    implementation("net.logstash.logback:logstash-logback-encoder:${logstashLogbackEncoderVersion}")

    runtimeOnly("ch.qos.logback:logback-classic")
    runtimeOnly("org.yaml:snakeyaml")

    testImplementation("io.kotest:kotest-runner-junit5:${kotestVersion}")
    testImplementation("io.kotest:kotest-assertions-core:${kotestVersion}")
    testImplementation("org.testcontainers:testcontainers:${testcontainersVersion}")
    testImplementation("org.testcontainers:localstack:${testcontainersVersion}")
    testImplementation("io.mockk:mockk:${mockkVersion}")
}

application {
    mainClass = "io.smileinspector.workflowjobs.ApplicationKt"
}

java {
    sourceCompatibility = JavaVersion.toVersion("21")
}

graalvmNative.toolchainDetection = false

micronaut {
    runtime("netty")
    testRuntime("kotest5")
    processing {
        incremental(true)
        annotations("io.smileinspector.workflowjobs.*")
    }
    aot {
        optimizeServiceLoading = false
        convertYamlToJava = false
        precomputeOperations = true
        cacheEnvironment = true
        optimizeClassLoading = true
        deduceEnvironment = true
        optimizeNetty = true
        replaceLogbackXml = false
    }
}

tasks.named<io.micronaut.gradle.docker.NativeImageDockerfile>("dockerfileNative") {
    jdkVersion = "21"
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }

    // https://github.com/kotest/kotest/issues/2765 — needed to run tests from the command line
    systemProperty("kotest.framework.classpath.scanning.config.disable", true)
    systemProperty("kotest.framework.classpath.scanning.autoscan.disable", true)
    systemProperty("kotest.framework.config.fqn", "io.kotest.provided.ProjectConfig")

    // Re-run tests even when Gradle sees no changed inputs
    outputs.upToDateWhen { false }
}
