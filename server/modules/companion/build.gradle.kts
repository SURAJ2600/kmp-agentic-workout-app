// Companion module (M10): the AI coach chat. The coach loop (LoopCoachAgent, our own: the Koog spike was a no-go, see
// docs/learn/koog-ai-agents.md §12) talks to models ONLY through the ai module's AiGateway, so routing, spend,
// fallbacks and the ai_calls log stay in one place. Bodies are the shared M10 DTOs.

plugins {
    id("yb.jvm-library")
    alias(libs.plugins.kotlin.serialization) // @Serializable tool results
}

dependencies {
    implementation(project(":server:core")) // logging, coroutines, auth (call.user), ApiException, Exposed JDBC
    implementation(project(":server:modules:identity")) // HealthAiConsent, users (time zone, units)
    implementation(project(":server:modules:memory")) // memory.memories (the coach's facts)
    implementation(project(":server:modules:catalog")) // catalog.exercises: search_exercises and the plan check
    implementation(project(":server:modules:training")) // training.*: get_history
    implementation(libs.exposed.json) // jsonb columns (sample lines, card payloads)
    implementation(libs.exposed.java.time)
    api(project(":server:modules:ai")) // AiGateway, AiMessage, AiTool
    api(project(":shared")) // CompanionStreamEvent, PlanCardDto

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.cio) // LiveEvals only: a real HTTP client to OpenRouter / a local Ollama
    testImplementation(libs.ktor.server.test.host) // a test SSE route: deltas must reach the client while a turn runs
    testImplementation(testFixtures(project(":server:core"))) // Testcontainers Postgres for the ai.* rows
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
    testRuntimeOnly(project(":server:migrations"))
}

// Same guard as the ai module: a real key in the developer's shell must never reach a test JVM.
val rolesScript = rootProject.file("infra/local/initdb/01-roles.sh")
tasks.test {
    useJUnitPlatform { excludeTags("live") } // LiveEvals call a real model: only `liveEvals` runs them
    environment("OPENROUTER_API_KEY", "")
    environment("OLLAMA_BASE_URL", "")
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
}

// The eval cases against a REAL model (plan M10 §3d), by hand: ./scripts/companion-evals.sh. Never in CI (no key).
// Needs OPENROUTER_API_KEY or OLLAMA_BASE_URL in the environment; the report goes to ~/Desktop/QA-findings/M10/.
val liveEvals by tasks.registering(Test::class) {
    description = "Runs the companion eval cases against a real model (OpenRouter or a local Ollama)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform { includeTags("live") }
    listOf("OPENROUTER_API_KEY", "OLLAMA_BASE_URL", "EVAL_MODEL", "EVAL_REPORT_DIR").forEach { name ->
        System.getenv(name)?.let { environment(name, it) }
    }
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
    outputs.upToDateWhen { false } // a model's answers change: always run
    testLogging { showStandardStreams = true }
}

// Coverage comes from `test` only; the live run must never be pulled into koverXmlReport / koverVerify.
kover {
    currentProject { instrumentation { disabledForTestTasks.add(liveEvals.name) } }
}
