// Holds only the Flyway SQL migrations (as resources), packaged into a jar that server/api depends on.
// Keeping them in their own module means a future migration job/CLI can reuse them without the API code.

plugins {
    `java-library`
}

// Same Java as every other server module (yb.jvm-library). Without this the jar would target whatever JVM runs
// Gradle (e.g. 25 when Android Studio pins the daemon JVM), and :server:api on Java 21 could no longer use it.
java {
    toolchain { languageVersion = JavaLanguageVersion.of(21) }
}
