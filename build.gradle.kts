plugins {
    id("org.jetbrains.kotlin.jvm") version "2.1.10"
    id("org.jetbrains.kotlin.plugin.allopen") version "2.1.10"
    id("com.google.devtools.ksp") version "2.1.10-1.0.29"
    id("io.micronaut.application") version "4.6.1"
    id("com.gradleup.shadow") version "8.3.7"
    id("io.micronaut.aot") version "4.6.1"
}

version = "1.0.0"
group = "io.smileinspector.configservice"

val kotlinVersion = project.properties["kotlinVersion"]
val coroutinesVersion = project.properties["coroutinesVersion"]
val micronautVersion = project.properties["micronautVersion"]
val kotestVersion = project.properties["kotest.version"]
val testcontainersVersion = project.properties["kotest.testcontainers.version"]
val kotest5Version = project.properties["micronaut.kotest5.version"]
val kotlinLoggingVersion = project.properties["kotlinLogging.version"]
val mockkVersion = project.properties["mockk.version"]
val testcontainersLocalstackVersion = project.properties["testcontainers.localstack.version"]
val testcontainersPostgresqlVersion = project.properties["testcontainers.postgresql.version"]
val logstashLogbackEncoderVersion = project.properties["logstashLogbackEncoderVersion"]

repositories {
    mavenCentral()
}

dependencies {
    ksp("io.micronaut.data:micronaut-data-processor")
    ksp("io.micronaut:micronaut-http-validation")
    ksp("io.micronaut.openapi:micronaut-openapi")
    ksp("io.micronaut.security:micronaut-security-annotations")
    ksp("io.micronaut.serde:micronaut-serde-processor")
    ksp("io.micronaut.validation:micronaut-validation-processor")
    compileOnly("io.micronaut.openapi:micronaut-openapi-annotations")
    implementation("com.fasterxml.jackson.core:jackson-databind")
    implementation("com.github.ben-manes.caffeine:caffeine")
    implementation("io.micronaut.aws:micronaut-aws-cloudwatch-logging")
    implementation("io.micronaut.data:micronaut-data-jdbc")
    implementation("io.micronaut.flyway:micronaut-flyway")
    implementation("io.micronaut:micronaut-retry")
    implementation("io.micronaut:micronaut-http-client")
    implementation("io.micronaut.sql:micronaut-jdbc-hikari")
    implementation("io.micronaut.micrometer:micronaut-micrometer-core")
    implementation("io.micronaut.micrometer:micronaut-micrometer-registry-new-relic-telemetry")
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:dynamodb")
    implementation("software.amazon.awssdk:ssm")
    implementation("io.micronaut.kotlin:micronaut-kotlin-runtime")
    implementation("io.micronaut.security:micronaut-security")
    implementation("io.micronaut.serde:micronaut-serde-jackson")
    implementation("io.micronaut.validation:micronaut-validation")
    implementation("io.micronaut:micronaut-context-propagation")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactive")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-slf4j:${coroutinesVersion}")
    implementation("io.github.oshai:kotlin-logging-jvm:${kotlinLoggingVersion}")
    implementation("net.logstash.logback:logstash-logback-encoder:${logstashLogbackEncoderVersion}")
    runtimeOnly("ch.qos.logback:logback-classic")
    runtimeOnly("com.fasterxml.jackson.module:jackson-module-kotlin")
    runtimeOnly("org.yaml:snakeyaml")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    testImplementation("ch.qos.logback:logback-classic")
    testImplementation("io.micronaut:micronaut-http-client")
    testImplementation("org.testcontainers:postgresql:${testcontainersPostgresqlVersion}")
    testImplementation("org.testcontainers:localstack:${testcontainersLocalstackVersion}")
    testImplementation("io.kotest:kotest-runner-junit5:${kotestVersion}")
    testImplementation("io.kotest:kotest-assertions-core:${kotestVersion}")
    testImplementation("io.kotest.extensions:kotest-extensions-testcontainers:${testcontainersVersion}")
    testImplementation("io.micronaut.test:micronaut-test-kotest5:${kotest5Version}")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test")
    testImplementation("io.mockk:mockk:${mockkVersion}")
    aotPlugins("io.micronaut.security:micronaut-security-aot")
}


application {
    mainClass = "io.smileinspector.configservice.ApplicationKt"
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
        annotations("io.smileinspector.configservice.*")
    }
    aot {
        // Please review carefully the optimizations enabled below
        // Check https://micronaut-projects.github.io/micronaut-aot/latest/guide/ for more details
        optimizeServiceLoading = false
        convertYamlToJava = false
        precomputeOperations = true
        cacheEnvironment = true
        optimizeClassLoading = true
        deduceEnvironment = true
        optimizeNetty = true
        replaceLogbackXml = false
        configurationProperties.put("micronaut.security.jwks.enabled", "false")
        configurationProperties.put("micronaut.security.openid-configuration.enabled", "false")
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

    // https://github.com/kotest/kotest/issues/3126
    // this resolves https://github.com/kotest/kotest/issues/2765 when running tests from the command line
    // available from KoTest 5.1
    systemProperty("kotest.framework.classpath.scanning.config.disable", true)
    systemProperty("kotest.framework.classpath.scanning.autoscan.disable", true)
    systemProperty("kotest.framework.config.fqn", "io.kotest.provided.ProjectConfig")

    // allows us to run the tests repeatedly without any compilation.
    // without this, Gradle decides that no inputs have changed, therefore, does not run the tests.
    outputs.upToDateWhen { false }
}
