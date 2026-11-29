// Shared server code used by every service (api, admin, worker): config, DB access, HTTP plugins,
// the JSON error shape, /healthz, and BuildInfo (version + git sha baked in at build time).

plugins {
    id("yb.jvm-library")
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures` // src/testFixtures: test helpers (fake verifier, Testcontainers Postgres) other modules reuse
}

dependencies {
    // `api` = services that depend on core also see these (like Android's `api` vs `implementation`).
    api(libs.ktor.server.core)
    api(libs.ktor.server.content.negotiation)
    api(libs.ktor.server.status.pages)
    api(libs.ktor.server.call.id)
    implementation(libs.ktor.server.cors)
    implementation(libs.ktor.server.body.limit)
    implementation(libs.ktor.server.call.logging)
    api(libs.ktor.server.auth) // routes call authenticate { } / call.principal()
    api(libs.ktor.server.rate.limit)
    api(libs.firebase.admin) // FirebaseAdmin.app() and the verifiers expose FirebaseApp / FirebaseAuth
    api(libs.ktor.serialization.kotlinx.json)
    api(libs.kotlinx.coroutines.core)
    api(libs.exposed.core)
    api(libs.exposed.jdbc)
    implementation(libs.exposed.java.time)
    implementation(libs.exposed.json)
    api(libs.logback.classic)
    runtimeOnly(libs.logstash.logback.encoder) // JSON log lines (referenced from logback.xml)
    implementation(libs.sentry)
    runtimeOnly(libs.sentry.logback) // SentryAppender (referenced from logback.xml)

    implementation(libs.hikari)
    implementation(libs.flyway.core)
    implementation(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.logstash.logback.encoder)

    // DatabaseIT: real Postgres in Docker (Testcontainers), the real migrations and the identity tables.
    testImplementation(project(":server:modules:identity"))
    testRuntimeOnly(project(":server:migrations"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)

    testFixturesImplementation(kotlin("test"))
    testFixturesApi(libs.testcontainers.postgresql)
}

// DatabaseIT starts Postgres with the same initdb script as local Docker (infra/local/initdb).
tasks.test {
    val rolesScript = rootProject.file("infra/local/initdb/01-roles.sh")
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
}

// ---- BuildInfo: writes build-info.properties (version + git sha) onto the classpath. ----
// The version comes from `server.version` in gradle.properties. The sha is "dev" unless you pass it, e.g. for an
// image:  ./gradlew :server:api:jibDockerBuild -Pserver.gitSha=$(git rev-parse --short HEAD)   (CI: $GITHUB_SHA).
// Reading git on every build would change this file on every commit and re-run all server tests for nothing.
val serverVersion = providers.gradleProperty("server.version")
val gitSha = providers.gradleProperty("server.gitSha").orElse("dev")

val generateBuildInfo = tasks.register<WriteProperties>("generateBuildInfo") {
    destinationFile = layout.buildDirectory.file("generated/build-info/build-info.properties")
    property("version", serverVersion)
    property("gitSha", gitSha)
}

sourceSets.main {
    resources.srcDir(generateBuildInfo.map { it.destinationFile.get().asFile.parentFile })
}
