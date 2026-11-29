// Catalog module: the exercise library and program templates (V006). Read side for the API (the delta phones sync
// from), publish side for the admin service, and where media files live (MediaStore). Responses are the shared
// DTOs from :shared (model/catalog), so the server and the apps agree on one JSON shape.

plugins {
    id("yb.jvm-library")
}

dependencies {
    api(libs.exposed.core)
    api(libs.exposed.java.time) // timestamp columns are part of the table objects the admin service queries
    implementation(libs.exposed.json) // jsonb columns (instructions, pending)
    implementation(project(":server:core")) // Exposed JDBC
    api(project(":shared")) // CatalogDeltaDto and friends

    // CatalogRepositoryIT: real Postgres (Testcontainers) migrated by the real SQL, used as app_api / app_admin.
    testImplementation(testFixtures(project(":server:core")))
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(project(":server:migrations"))
}

// TestPostgres starts Postgres with the same initdb script as local Docker (infra/local/initdb).
tasks.test {
    val rolesScript = rootProject.file("infra/local/initdb/01-roles.sh")
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
}
