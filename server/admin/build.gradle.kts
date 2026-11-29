// Admin panel (M03): server-rendered HTML pages (kotlinx.html + vendored htmx) where staff edit the exercise
// catalog and programs, publish catalog versions, and manage admins. Sign-in = Google (Firebase Auth emulator
// locally) + a server-side TOTP second step; every write lands in admin.audit_log in the same transaction.
// Run: ./gradlew :server:admin:run (port 8090)   Container image: ./gradlew :server:admin:jibDockerBuild

plugins {
    id("yb.ktor-service")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(project(":server:modules:catalog"))
    implementation(project(":server:modules:ai")) // ai.* tables + enums for the AI pages (M09)
    implementation(libs.ktor.client.cio) // price refresh from OpenRouter's public model list
    implementation(libs.ktor.server.html.builder)
    implementation(libs.zxing.core)
    implementation(libs.exposed.java.time)
    implementation(libs.exposed.json)
    runtimeOnly(project(":server:migrations"))

    testImplementation(testFixtures(project(":server:core")))
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock) // MockEngine: a fake OpenRouter model list
}

// `./gradlew :server:admin:run` is local: it trusts the Auth emulator (refused outside APP_ENV=local|dev, see
// FirebaseConfig) and uses a fixed, throwaway TOTP key unless you set ADMIN_TOTP_KEY yourself.
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir // so media.dir "infra/local/media" is the repo's folder
    environment("APP_ENV", System.getenv("APP_ENV") ?: "local")
    environment("FIREBASE_AUTH_EMULATOR_HOST", System.getenv("FIREBASE_AUTH_EMULATOR_HOST") ?: "localhost:9099")
}

tasks.test {
    // AdminModuleIT boots the real module(), which (like `run`) only starts locally against the Auth emulator.
    environment("APP_ENV", System.getenv("APP_ENV") ?: "local")
    environment("FIREBASE_AUTH_EMULATOR_HOST", System.getenv("FIREBASE_AUTH_EMULATOR_HOST") ?: "localhost:9099")
    // TestPostgres starts Postgres with the same initdb script as local Docker (infra/local/initdb).
    val rolesScript = rootProject.file("infra/local/initdb/01-roles.sh")
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
}

jib {
    container.ports = listOf("8090")
}
