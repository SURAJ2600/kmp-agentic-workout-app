// Background worker (email, sync jobs, AI tasks). M11: the nightly memory consolidation — POST /jobs/memory/nightly
// fans out one task per user onto a TaskQueue (in-process now, Cloud Tasks in M19). The job endpoints exist only with
// APP_ENV=local; staging/prod refuse to start until the M19 OIDC check is wired (WorkerWiring).
// Run: ./gradlew :server:worker:run (port 8091; scripts/memory-nightly.sh does it for you)
// Container image: ./gradlew :server:worker:jibDockerBuild

plugins {
    id("yb.ktor-service")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(project(":server:modules:ai")) // AiWiring: the same gateway, kill switches, spend guard as the API
    implementation(project(":server:modules:memory")) // ConsolidationJob, Sweep
    runtimeOnly(project(":server:migrations"))

    testImplementation(libs.kotlinx.coroutines.test)
    // M17 privacy jobs: real Postgres (Testcontainers) with the same roles as local Docker.
    testImplementation(testFixtures(project(":server:core")))
    testImplementation(libs.testcontainers.junit.jupiter)
}

jib {
    container.ports = listOf("8091")
}

// `./gradlew :server:worker:run` is local (APP_ENV=local): the only place the job endpoints exist until M19.
// The hard delete erases the Firebase user in the local Auth emulator (infra/local) unless you set the variable.
tasks.named<JavaExec>("run") {
    environment("APP_ENV", System.getenv("APP_ENV") ?: "local")
    environment("FIREBASE_AUTH_EMULATOR_HOST", System.getenv("FIREBASE_AUTH_EMULATOR_HOST") ?: "localhost:9099")
}

// A real OPENROUTER_API_KEY exported in the developer's shell must never reach a test JVM.
tasks.test {
    environment("OPENROUTER_API_KEY", "")
    // HardDeleteIT's Firebase case talks to the local Auth emulator; it is skipped when the emulator isn't running.
    environment("FIREBASE_AUTH_EMULATOR_HOST", System.getenv("FIREBASE_AUTH_EMULATOR_HOST") ?: "localhost:9099")
    // TestPostgres starts Postgres with the same initdb script as local Docker (infra/local/initdb).
    val rolesScript = rootProject.file("infra/local/initdb/01-roles.sh")
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
    // ExportJobIT builds a 20k-message export (~160 MB of chat text) inside this cap: it only fits when streamed.
    maxHeapSize = "256m"
}
