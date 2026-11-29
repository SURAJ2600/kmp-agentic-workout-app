// Root settings: names the build, says where plugins/libraries come from, and lists every module.
// Modules: shared (KMP), androidApp, and the server: core (shared server code), modules/* (one per domain),
// api / admin / worker (runnable Ktor services) and migrations (Flyway SQL files). tools/* are build-time helpers.

rootProject.name = "yeahbuddy"

pluginManagement {
    includeBuild("build-logic") // our convention plugins: yb.jvm-library, yb.ktor-service
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Lets Gradle find (or download) the JDK version a module asks for via jvmToolchain(...).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

include(":shared")
include(":androidApp")
include(":server:core")
include(":server:modules:identity")
include(":server:modules:catalog")
include(":server:modules:training")
include(":server:modules:ai")
include(":server:modules:companion")
include(":server:modules:memory")
include(":server:api")
include(":server:admin")
include(":server:worker")
include(":server:migrations")
include(":tools:design-tokens")
include(":tools:catalog-import")
