// Catalog import: loads the free-exercise-db dataset into the catalog as drafts (with its images), publishes the
// first catalog version locally, and exports the snapshot the apps bundle. See tools/catalog-import/README.md.
//   ./gradlew :tools:catalog-import:run --args="import --source infra/local/free-exercise-db"
//   ./gradlew :tools:catalog-import:run --args="publish-initial"
//   ./gradlew :tools:catalog-import:run --args="export-snapshot"

plugins {
    id("yb.jvm-library")
    application
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(project(":server:core")) // Database (Flyway + Hikari + Exposed), DeployEnv
    implementation(project(":server:modules:catalog")) // tables, CatalogPublisher, CatalogRepository, media store
    implementation(libs.kotlinx.serialization.json)
    runtimeOnly(project(":server:migrations"))

    // CatalogImportIT: real Postgres (Testcontainers) migrated by the real SQL, written as app_admin.
    testImplementation(testFixtures(project(":server:core")))
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
}

application {
    mainClass = "app.yeahbuddy.tools.catalog.MainKt"
}

// Relative paths in --args (e.g. --source infra/local/free-exercise-db) mean the repo root, and the defaults
// (media folder, snapshot file) point into this repo. APP_ENV defaults to local, like :server:api:run.
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
    environment("APP_ENV", System.getenv("APP_ENV") ?: "local")
}

// TestPostgres starts Postgres with the same initdb script as local Docker (infra/local/initdb).
tasks.test {
    val rolesScript = rootProject.file("infra/local/initdb/01-roles.sh")
    inputs.file(rolesScript)
    systemProperty("yb.initdbRolesScript", rolesScript.absolutePath)
}
