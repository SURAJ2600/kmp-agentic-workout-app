// AI module: the one door every server-side cloud AI call goes through (M09). Holds the provider-neutral types,
// the OpenRouter provider (Ktor client, hand-parsed SSE stream), a fake provider for local/dev and tests, and
// the cost maths (micro-dollars as Long, never Double).

plugins {
    id("yb.jvm-library")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(project(":server:core")) // Exposed JDBC, coroutines, logging
    api(libs.exposed.core)
    api(libs.exposed.java.time) // timestamp columns (ai.* tables)
    api(libs.kotlinx.serialization.json) // JsonObject in AiTool / AiRequest
    api(libs.ktor.client.core) // OpenRouterProvider takes an HttpClient
    implementation(libs.ktor.client.cio)

    testImplementation(libs.ktor.client.mock) // MockEngine: a fake OpenRouter (like OkHttp's MockWebServer)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(testFixtures(project(":server:core"))) // Testcontainers Postgres for the ai.* ITs
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
    testRuntimeOnly(project(":server:migrations"))
}

// A real OPENROUTER_API_KEY exported in the developer's shell must never reach a test JVM.
// TestPostgres starts Postgres with the same initdb script as local Docker (infra/local/initdb).
tasks.test {
    environment("OPENROUTER_API_KEY", "")
    val rolesScript = rootProject.file("infra/local/initdb/01-roles.sh")
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
}
