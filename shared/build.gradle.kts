// The shared Kotlin Multiplatform module: models, business rules, networking, local DB and DI.
// Compiled for Android (AAR), iOS (Shared.framework, used by Xcode) and JVM (used by the server).

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
    alias(libs.plugins.skie)
    alias(libs.plugins.openapi.generator)
    alias(libs.plugins.kover) // code coverage of the JVM tests; aggregated at the root (./gradlew koverVerify)
}

// Where openApiGenerate writes the API models (configured further down).
val openApiOutput = layout.buildDirectory.dir("generated/openapi")

kotlin {
    // AGP 9's replacement for `androidTarget {}` (the old com.android.library + KMP combo is retired).
    android {
        namespace = "app.yeahbuddy.shared"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget = JvmTarget.JVM_17 }
        withHostTest {} // also run commonTest on the JVM as Android unit tests
    }

    // iOS: build a static framework called "Shared" that Xcode links (see iosApp/project.yml).
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
            binaryOption("bundleId", "app.yeahbuddy.shared")
        }
    }

    // JVM: lets server/api reuse the @Serializable models (e.g. ConfigResponse).
    jvm {
        compilerOptions { jvmTarget = JvmTarget.JVM_17 }
    }

    sourceSets {
        // Generated API models (see openApiGenerate below); the task runs before anything compiles.
        commonMain {
            kotlin.srcDir(tasks.named("openApiGenerate").map { openApiOutput.get().dir("src/commonMain/kotlin") })
        }
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime) // LocalDate, TimeZone: day boundaries for the Today stats
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.core)
            implementation(libs.multiplatform.settings)
            implementation(libs.sentry.kmp) // crash reporting; only started when a DSN is configured
            implementation(libs.sqldelight.coroutines)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.turbine) // test StateFlow/Flow emissions one by one
            implementation(libs.koin.test)
            implementation(libs.multiplatform.settings.test) // MapSettings: in-memory Settings for tests
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.sqldelight.android.driver)
            implementation(libs.koin.android)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.sqldelight.native.driver)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.cio)
            implementation(libs.sqldelight.sqlite.driver)
            implementation(libs.multiplatform.settings.test) // MapSettings: the JVM target only runs tests/server
        }
    }
}

// ---- API models generated from the contract (docs/6-openapi.yaml) ----
// Models only (no client code): @Serializable data classes in app.yeahbuddy.model.api, written to build/ and
// compiled into commonMain. Never edit docs/6-openapi.yaml to please the generator; work around it here.
//   ./gradlew :shared:openApiGenerate   # regenerate (also runs before every compile)

// The generator's Kotlin template can't render an object that has `properties` AND `additionalProperties: true`
// (the webhook payloads): it emits `: HashMap<...>()()()`. We generate from a copy without that flag on such
// objects. Same behaviour at runtime: our Json config ignores unknown keys anyway.
val openApiSpec = rootProject.layout.projectDirectory.file("docs/6-openapi.yaml")
val preparedOpenApiSpec = layout.buildDirectory.file("openapi/6-openapi.yaml")
val prepareOpenApiSpec = tasks.register("prepareOpenApiSpec") {
    inputs.file(openApiSpec)
    outputs.file(preparedOpenApiSpec)
    doLast {
        val yaml = com.fasterxml.jackson.dataformat.yaml.YAMLMapper() // on the classpath via the generator plugin
        val root = yaml.readTree(openApiSpec.asFile)
        fun dropOpenFlag(node: com.fasterxml.jackson.databind.JsonNode) {
            if (node is com.fasterxml.jackson.databind.node.ObjectNode &&
                node.has("properties") &&
                node.path("additionalProperties").isBoolean
            ) {
                node.remove("additionalProperties")
            }
            node.forEach(::dropOpenFlag)
        }
        dropOpenFlag(root)
        yaml.writeValue(preparedOpenApiSpec.get().asFile.apply { parentFile.mkdirs() }, root)
    }
}

openApiGenerate {
    generatorName = "kotlin"
    library = "multiplatform" // kotlinx-serialization models that compile for every KMP target
    inputSpec = preparedOpenApiSpec
    outputDir = openApiOutput
    modelPackage = "app.yeahbuddy.model.api"
    globalProperties = mapOf("models" to "", "modelDocs" to "false", "modelTests" to "false")
    // No enumUnknownDefaultCase: the multiplatform template adds the extra enum entry but no fallback serializer,
    // so an unknown value would still throw. Until that's solved, decode enum-like fields the apps rely on as String.
    configOptions = mapOf("dateLibrary" to "string") // format: date stays a String (no kotlinx-datetime needed)
    typeMappings = mapOf(
        "DateTime" to "kotlin.time.Instant",
        "AnyType" to "JsonElement",
    )
    importMappings = mapOf("JsonElement" to "kotlinx.serialization.json.JsonElement")
    // A schema called "Companion" would clash with Kotlin's `Companion` object inside other models.
    modelNameMappings = mapOf("Companion" to "CompanionSettings")
}
tasks.named("openApiGenerate") { dependsOn(prepareOpenApiSpec) }

// Generates type-safe Kotlin from src/commonMain/sqldelight/**/*.sq
sqldelight {
    databases {
        create("YeahBuddyDatabase") {
            packageName = "app.yeahbuddy.db"
            // Schema v1 (Workout.sq only) is already on dev phones, so new tables arrive through migrations
            // (src/commonMain/sqldelight/migrations/<from>.sqm). verifyMigrations checks, on every build, that the
            // v1 schema file (databases/1.db) plus every migration equals the schema the .sq files describe.
            schemaOutputDirectory = file("src/commonMain/sqldelight/databases")
            verifyMigrations = true
        }
    }
}

// ---- sentry-cocoa for the Kotlin/Native test executables ----
// The Sentry KMP SDK calls Sentry's iOS SDK (sentry-cocoa). The app links it through Swift Package Manager
// (iosApp/project.yml). The Kotlin iOS *test* executables are linked by Gradle instead, so they need the same
// framework on disk: we download the pinned release once (sha256-checked) and point the linker at it.
// Sentry's static framework contains Swift code, so the linker also needs the Swift runtime search paths.

/** Downloads a released .xcframework zip once into Gradle's user cache (survives `clean`), checks sha256, unzips. */
abstract class DownloadXcframeworkTask : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    /** Receives `<name>.xcframework/` (e.g. Sentry.xcframework). */
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun download() {
        val dir = outputDir.get().asFile
        val marker = File(dir, ".sha256")
        if (marker.isFile && marker.readText() == sha256.get()) return // already there (e.g. another worktree)

        dir.deleteRecursively()
        dir.mkdirs()
        val zip = File(dir, "download.zip")
        URI(url.get()).toURL().openStream().use { input -> zip.outputStream().use { input.copyTo(it) } }

        val actual = sha256Of(zip)
        if (actual != sha256.get()) {
            zip.delete()
            throw GradleException("sha256 mismatch for ${url.get()}: expected ${sha256.get()}, got $actual")
        }
        // ditto keeps the symlinks inside framework bundles (java.util.zip would turn them into plain files).
        exec.exec { commandLine("ditto", "-x", "-k", zip.absolutePath, dir.absolutePath) }
        zip.delete()
        marker.writeText(sha256.get())
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val BUFFER_BYTES = 1 shl 16
    }
}

val sentryCocoaVersion = libs.versions.sentry.cocoa.get()
val downloadSentryCocoa = tasks.register<DownloadXcframeworkTask>("downloadSentryCocoa") {
    url = "https://github.com/getsentry/sentry-cocoa/releases/download/$sentryCocoaVersion/Sentry.xcframework.zip"
    sha256 = "593897dbdee24febeef45208b13960a4b389c5dbd25f64b1b3cb94c30291ed55" // from the GitHub release
    outputDir = gradle.gradleUserHomeDir.resolve("caches/yeahbuddy/sentry-cocoa/$sentryCocoaVersion")
}

if (System.getProperty("os.name").startsWith("Mac")) {
    val xcode = providers.exec { commandLine("xcode-select", "-p") }.standardOutput.asText.get().trim()
    val xcframework = downloadSentryCocoa.get().outputDir.get().dir("Sentry.xcframework").asFile
    fun KotlinNativeTarget.linkSentryCocoaForTests(slice: String, sdk: String) {
        val sdkPath = providers.exec { commandLine("xcrun", "--sdk", sdk, "--show-sdk-path") }
            .standardOutput.asText.get().trim()
        binaries.getTest(NativeBuildType.DEBUG).linkerOpts(
            "-F${xcframework.resolve(slice)}",
            "-L$xcode/Toolchains/XcodeDefault.xctoolchain/usr/lib/swift/$sdk",
            "-L$sdkPath/usr/lib/swift",
        )
        tasks.named("linkDebugTest${name.replaceFirstChar(Char::uppercase)}") { dependsOn(downloadSentryCocoa) }
    }
    kotlin.iosSimulatorArm64().linkSentryCocoaForTests(slice = "ios-arm64_x86_64-simulator", sdk = "iphonesimulator")
    kotlin.iosArm64().linkSentryCocoaForTests(slice = "ios-arm64_arm64e", sdk = "iphoneos")
}

// The Android release art-profile step reads generated sources; make the generator run first.
tasks.matching { it.name == "prepareAndroidMainArtProfile" }.configureEach { dependsOn("openApiGenerate") }
