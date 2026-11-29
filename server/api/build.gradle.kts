// The public Ktor HTTP API for the apps. Reuses models from :shared (its JVM target), server code from
// :server:core, feature modules from :server:modules:*, and SQL from :server:migrations.
// Run: ./gradlew :server:api:run   Container image: ./gradlew :server:api:jibDockerBuild

plugins {
    id("yb.ktor-service")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":server:modules:identity"))
    implementation(project(":server:modules:catalog"))
    implementation(project(":server:modules:training"))
    implementation(project(":server:modules:ai"))
    implementation(project(":server:modules:companion"))
    implementation(project(":server:modules:memory")) // HealthDataHooks for identity (withdrawal wipe, injuries)
    implementation(libs.ktor.server.compression) // gzip for GET /v1/catalog
    runtimeOnly(project(":server:migrations"))

    testImplementation(libs.kotlinx.coroutines.test)
    // IdentityApiIT: real Postgres (Testcontainers) + the fake ID-token verifier from :server:core's testFixtures.
    testImplementation(testFixtures(project(":server:core")))
    testImplementation(libs.testcontainers.junit.jupiter)
}

// `dev` source set (server/api/src/dev): dev-only code such as POST /v1/dev/ai/ping and an allow-all AI access
// policy. Like an Android `dev` product flavor: on the classpath of `run` and the tests, NEVER in the container image
// (Jib packages `main` only). DevCodeAbsentFromImageTest proves it by loading the image's exact classpath.
val dev by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += output + compileClasspath
}

// What Jib puts in the image: the main classes + resources and the configuration Jib packages (runtimeClasspath).
val imageClasspath: FileCollection =
    sourceSets.main.get().output + configurations.getByName(jib.configurationName.get())

sourceSets.test { runtimeClasspath += dev.output }

// `./gradlew :server:api:run` is local (APP_ENV=local) and talks to the local Auth emulator (infra/local) unless you
// set the variables yourself. Images (jib) get no defaults: a real environment must never point the Admin SDK at an
// emulator, and without APP_ENV=local|dev the server refuses to (FirebaseConfig).
tasks.named<JavaExec>("run") {
    classpath += dev.output
    environment("APP_ENV", System.getenv("APP_ENV") ?: "local")
    environment("FIREBASE_AUTH_EMULATOR_HOST", System.getenv("FIREBASE_AUTH_EMULATOR_HOST") ?: "localhost:9099")
    // Exercise images written by tools/catalog-import (git-ignored), served at /media/* in local/dev only.
    environment("MEDIA_DIR", System.getenv("MEDIA_DIR") ?: rootProject.file("infra/local/media").absolutePath)
}

// FirebaseEmulatorIT talks to the local Auth emulator (infra/local); it is skipped when the emulator isn't running.
tasks.test {
    environment("APP_ENV", System.getenv("APP_ENV") ?: "local")
    environment("FIREBASE_AUTH_EMULATOR_HOST", System.getenv("FIREBASE_AUTH_EMULATOR_HOST") ?: "localhost:9099")
    // TestPostgres starts Postgres with the same initdb script as local Docker (infra/local/initdb).
    val rolesScript = rootProject.file("infra/local/initdb/01-roles.sh")
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
    // A real key in the developer's shell must never reach a test JVM; tests use the fake model.
    environment("OPENROUTER_API_KEY", "")
    environment("AI_PROVIDER", "fake")
    environment("OLLAMA_BASE_URL", "") // a developer's local Ollama must not change what the tests talk to
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dyb.imageClasspath=" + imageClasspath.asPath) }
}

jib {
    container.ports = listOf("8080")
}
