// `yb.jvm-library`: a Kotlin/JVM library on Java 21 with JUnit 5 (+ MockK) tests and Kover coverage.
// Used by every server module. Coverage is aggregated and verified at the root (./gradlew koverVerify).
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.kotlin
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")
        pluginManager.apply("java-library") // gives modules the `api(...)` configuration
        pluginManager.apply("org.jetbrains.kotlinx.kover") // version comes from the root build's plugins block

        extensions.configure<KotlinJvmProjectExtension> { jvmToolchain(JAVA_VERSION) }

        val libs = libs
        dependencies {
            add("testImplementation", kotlin("test"))
            add("testImplementation", platform(libs.findLibrary("junit-bom").get()))
            add("testImplementation", libs.findLibrary("junit-jupiter").get())
            add("testImplementation", libs.findLibrary("mockk").get())
            add("testRuntimeOnly", libs.findLibrary("junit-platform-launcher").get())
        }
        tasks.withType<Test>().configureEach { useJUnitPlatform() }
    }

    private companion object {
        const val JAVA_VERSION = 21
    }
}

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")
