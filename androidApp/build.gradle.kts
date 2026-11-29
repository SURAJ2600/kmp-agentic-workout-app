// The Android app: Jetpack Compose UI on top of :shared. AGP 9 compiles Kotlin itself ("built-in Kotlin"),
// so there is no org.jetbrains.kotlin.android plugin here. App id/name come from gradle.properties.

import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

val appId = providers.gradleProperty("app.id").get()
val appName = providers.gradleProperty("app.name").get()

// Optional overrides. Staging URL: -Pyb.apiBaseUrl.staging=https://…/ (or in ~/.gradle/gradle.properties).
// Sentry DSN: `yb.sentryDsn=…` in local.properties (git-ignored); empty = crash reporting off.
val stagingApiBaseUrl = providers.gradleProperty("yb.apiBaseUrl.staging")
    .orElse("https://api-staging.yeahbuddy.invalid/").get()
val sentryDsn = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText
    .map { text -> Properties().apply { load(text.reader()) }.getProperty("yb.sentryDsn").orEmpty() }
    .orElse("").get()

/** A Kotlin string literal for buildConfigField. */
fun quoted(value: String) = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

android {
    namespace = "app.yeahbuddy.android" // Kotlin package for R/BuildConfig; independent of applicationId
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = appId
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.compileSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"

        resValue("string", "app_name", appName)
        buildConfigField("String", "SENTRY_DSN", quoted(sentryDsn))
        // Firebase Auth: blank = this build can't sign in (staging/prod until their projects exist in M19).
        buildConfigField("String", "FIREBASE_PROJECT_ID", quoted(""))
        buildConfigField("String", "AUTH_EMULATOR_HOST", quoted(""))
    }

    // One flavor per environment, so dev, staging and prod can be installed side by side.
    // Build/run e.g. ./gradlew :androidApp:installDevDebug. BuildConfig.FLAVOR becomes the AppEnvironment name.
    flavorDimensions += "env"
    productFlavors {
        create("dev") {
            dimension = "env"
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "$appName Dev")
            // 10.0.2.2 is how the Android emulator reaches your Mac's localhost (cleartext allowed in dev only).
            buildConfigField("String", "API_BASE_URL", quoted("http://10.0.2.2:8080/"))
            // The local Firebase Auth emulator (./scripts/dev-up.sh). A demo- project can never reach real Firebase.
            buildConfigField("String", "FIREBASE_PROJECT_ID", quoted("demo-yeahbuddy"))
            buildConfigField("String", "AUTH_EMULATOR_HOST", quoted("10.0.2.2:9099"))
        }
        create("staging") {
            dimension = "env"
            applicationIdSuffix = ".staging"
            resValue("string", "app_name", "$appName Staging")
            buildConfigField("String", "API_BASE_URL", quoted(stagingApiBaseUrl))
        }
        create("prod") {
            dimension = "env"
            // Placeholder until the real domain exists (.invalid can never resolve).
            buildConfigField("String", "API_BASE_URL", quoted("https://api.yeahbuddy.invalid/"))
        }
    }

    // Per-flavor sign-in wiring (FlavorAuth): src/dev has the emulator and the fake Google/Apple dialog;
    // staging and prod share src/signInUnavailable until their Firebase projects exist (M19).
    sourceSets {
        // The bundled exercise catalog (shared/catalog/catalog-snapshot.json, from tools/catalog-import), read by
        // the shared AssetCatalogSnapshot: the library works on the first start, offline.
        getByName("main").assets.srcDir(rootProject.file("shared/catalog"))
        getByName("staging").kotlin.srcDir("src/signInUnavailable/kotlin")
        getByName("prod").kotlin.srcDir("src/signInUnavailable/kotlin")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    // Robolectric needs the merged resources (strings, drawables, fonts) in host tests.
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // Android lint (./gradlew :androidApp:lintDebug): errors fail the build; warnings are reported, not fatal.
    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
    }
}

dependencies {
    implementation(project(":shared"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.adaptive.navigation.suite)
    implementation(libs.compose.material3.adaptive.layout)
    implementation(libs.compose.material3.adaptive.navigation)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.ktor3)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.work.runtime.ktx) // M06: background sync

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.mlkit.genai.prompt) // M10: on-device summary line (Gemini Nano via AICore)

    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)

    // Android host tests run on JUnit 4 (what Robolectric and Compose UI tests use).
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.mockk) // JVM-only mocking library: allowed in Android host tests, not in :shared
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    // Compose UI tests on the JVM: Robolectric stands in for the device; ui-test-manifest adds the test Activity.
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    debugImplementation(libs.compose.ui.test.manifest)
}
