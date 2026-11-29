// Root build file: declares plugins once (apply false) so every module shares the same plugin versions.
// Real configuration lives in each module's own build.gradle.kts.
// Lint lives here: Spotless (ktlint + Compose rules, auto-format) and detekt (static analysis) cover every module.
// Compose rules run only in ktlint: compose-rules' detekt artifact needs detekt 2.0-alpha.
//   ./gradlew spotlessApply   # format all Kotlin
//   ./gradlew spotlessCheck detekt   # what CI and scripts/lint.sh run
// Coverage (Kover) is aggregated here over :shared (JVM tests) and every server module:
//   ./gradlew koverHtmlReport   # build/reports/kover/html/index.html
//   ./gradlew koverVerify       # fails below 80% line coverage

import io.gitlab.arturbosch.detekt.Detekt

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.sqldelight) apply false
    alias(libs.plugins.skie) apply false
    alias(libs.plugins.jib) apply false
    alias(libs.plugins.openapi.generator) apply false
    alias(libs.plugins.spotless)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
}

val minLineCoveragePercent = 80

// Generated or tool-owned folders that lint must never touch.
val lintExcludes =
    listOf(
        "**/build/**",
        "**/.gradle/**",
        "**/.kotlin/**",
        "**/node_modules/**",
        "**/generated/**",
        ".claude/worktrees/**",
    )

// Excludes applied while walking, so Gradle never descends into build/ (e.g. iosApp/build.noindex/SourcePackages holds
// third-party SPM checkouts with their own .kt files and broken symlinks).
fun lintSources(pattern: String) = fileTree(rootDir) {
    include(pattern)
    exclude(lintExcludes)
}

spotless {
    val ktlintVersion = libs.versions.ktlint.get()
    val composeRules = libs.compose.rules.ktlint.get().toString()
    // The pre-commit hook passes -PspotlessRatchetFrom=HEAD: then only files changed since HEAD are formatted.
    providers.gradleProperty("spotlessRatchetFrom").orNull?.let { ratchetFrom(it) }
    kotlin {
        target(lintSources("**/*.kt"))
        // Rule settings (code style, max line length, Compose naming) come from .editorconfig.
        ktlint(ktlintVersion).customRuleSets(listOf(composeRules))
    }
    kotlinGradle {
        target(lintSources("**/*.kts"))
        ktlint(ktlintVersion)
    }
}

detekt {
    buildUponDefaultConfig = true // start from detekt's defaults, override only what config/detekt/detekt.yml says
    config.setFrom("config/detekt/detekt.yml")
    parallel = true
    // One detekt run at the root over every module's Kotlin sources (no type resolution needed).
    source.setFrom("shared/src", "androidApp/src", "server", "build-logic", "tools")
}

tasks.withType<Detekt>().configureEach {
    exclude(lintExcludes)
    reports {
        html.required = true
        sarif.required = true // GitHub code scanning can read this later
        xml.required = false
        txt.required = false
        md.required = false
    }
}

// detekt 1.23.x is built with Kotlin 2.0.21. Keep its own classpath on that compiler so it can't be
// "upgraded" to the project's Kotlin 2.4 (which would crash it). This does not affect app/server code.
configurations.matching { it.name == "detekt" }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") {
            useVersion(libs.versions.detekt.kotlin.get())
            because(
                "detekt ${libs.versions.detekt.asProvider().get()} embeds Kotlin ${libs.versions.detekt.kotlin.get()}",
            )
        }
    }
}

// ---- Coverage (Kover) ----
dependencies {
    kover(project(":shared"))
    kover(project(":server:core"))
    kover(project(":server:modules:identity"))
    kover(project(":server:modules:catalog"))
    kover(project(":server:modules:training"))
    kover(project(":server:modules:ai"))
    kover(project(":server:modules:companion"))
    kover(project(":server:modules:memory"))
    kover(project(":server:api"))
    kover(project(":server:admin"))
    kover(project(":server:worker"))
}

kover {
    reports {
        filters {
            excludes {
                packages("app.yeahbuddy.db") // SQLDelight-generated queries
                packages("app.yeahbuddy.model.api") // OpenAPI-generated models (checked by the contract tests)
                packages("app.yeahbuddy.di") // Koin wiring (checked by KoinModulesCheckTest, not by line counts)
                classes("*\$\$serializer") // kotlinx-serialization-generated serializers
            }
        }
        verify {
            rule("Shared (non-UI) and server line coverage") {
                minBound(minLineCoveragePercent)
            }
        }
    }
}
