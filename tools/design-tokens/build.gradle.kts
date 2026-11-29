// Design-token generator: turns docs/design/tokens.json into Compose (Android), Swift + colour assets (iOS)
// and CSS custom properties (web). Outputs are checked in so Xcode and the web never need Gradle first.
//   ./gradlew :tools:design-tokens:generate   # rewrite the generated files after editing tokens.json
//   ./gradlew :tools:design-tokens:check      # tests + fail if any generated file is stale (CI runs this)

plugins {
    id("yb.jvm-library")
    application
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
}

application {
    mainClass = "app.yeahbuddy.tools.tokens.MainKt"
}

val repoRoot = rootProject.layout.projectDirectory.asFile.absolutePath

fun JavaExec.runGenerator(mode: String) {
    group = "design tokens"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = application.mainClass
    args(mode, repoRoot)
}

tasks.register<JavaExec>("generate") {
    description = "Writes the Android, iOS and web token files from docs/design/tokens.json."
    runGenerator("generate")
}

val checkDesignTokens = tasks.register<JavaExec>("checkDesignTokens") {
    description = "Fails if a generated token file differs from what tokens.json produces."
    runGenerator("check")
}

tasks.check { dependsOn(checkDesignTokens) }

tasks.test {
    systemProperty("yb.repoRoot", repoRoot) // GoldenTest compares against the checked-in files
}
