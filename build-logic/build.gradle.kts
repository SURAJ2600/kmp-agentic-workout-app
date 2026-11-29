// Compiles the convention plugins in src/main/kotlin and registers their ids.
// Kotlin and Jib plugins are compileOnly: at runtime the main build already has them on its classpath
// (root build.gradle.kts declares them `apply false`), so there is exactly one copy of each.

plugins {
    `kotlin-dsl`
}

dependencies {
    compileOnly(libs.kotlin.gradle.plugin)
    compileOnly(libs.jib.gradle.plugin)
}

gradlePlugin {
    plugins {
        register("jvmLibrary") {
            id = "yb.jvm-library"
            implementationClass = "JvmLibraryConventionPlugin"
        }
        register("ktorService") {
            id = "yb.ktor-service"
            implementationClass = "KtorServiceConventionPlugin"
        }
    }
}
