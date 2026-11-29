// build-logic: an "included build" that holds our own Gradle convention plugins (shared build setup).
// Think of it as a tiny library of build rules that server modules apply with one line: id("yb.jvm-library").

rootProject.name = "build-logic"

dependencyResolutionManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    // Reuse the main build's version catalog so versions still live in one place.
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}
