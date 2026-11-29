// Memory module (M11): what the AI coach remembers about a user (memory.* tables, V008 + V014). MemoryStore is the
// ONLY code that reads or writes those tables, and every call checks the health_ai consent inside its transaction
// (plan M11 §4 row 3). Identity calls in through HealthDataHooks (onboarding injuries, the withdrawal wipe).
// consolidation/ is the nightly tidy-up (S5) the worker service runs; its one model call goes through AiGateway.

plugins {
    id("yb.jvm-library")
}

dependencies {
    implementation(project(":server:core")) // Exposed JDBC
    api(project(":server:modules:identity")) // HealthAiConsent, HealthDataLock, the hooks this module implements
    implementation(libs.exposed.json) // memory_events.before (jsonb)
    implementation(libs.exposed.java.time)
    api(project(":shared")) // MemoryCategory, MemorySource, MemoryLimits, ProfileRules (body areas, sides)
    api(project(":server:modules:ai")) // AiGateway: the nightly consolidation's one model call (memory_upkeep)

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host) // MemoryRoutesIT: the /v1/memories routes over real routing
    testImplementation(testFixtures(project(":server:core"))) // Testcontainers Postgres
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.flyway.core) // MemoryMigrationIT migrates a second database in two halves
    testRuntimeOnly(project(":server:migrations"))
}

val rolesScript = rootProject.file("infra/local/initdb/01-roles.sh")
tasks.test {
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
}
