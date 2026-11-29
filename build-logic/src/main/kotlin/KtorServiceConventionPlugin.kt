// `yb.ktor-service`: a runnable Ktor server (./gradlew :server:<name>:run) packaged as a container image
// with Jib (./gradlew :server:<name>:jibDockerBuild -> image "yeahbuddy-<name>"). Brings :server:core, the Netty
// engine and Ktor's test host, so a service's build file only adds its own dependencies and sets its port.
import com.google.cloud.tools.jib.gradle.JibExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaApplication
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies

class KtorServiceConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("yb.jvm-library")
        pluginManager.apply("application")
        pluginManager.apply("com.google.cloud.tools.jib")

        // EngineMain reads src/main/resources/application.conf (port, module list) and starts Netty.
        extensions.configure<JavaApplication> { mainClass.set(KTOR_MAIN) }

        val libs = libs
        dependencies {
            add("implementation", project(":server:core"))
            add("implementation", libs.findLibrary("ktor-server-netty").get())
            add("testImplementation", libs.findLibrary("ktor-server-test-host").get())
        }

        // Builds an OCI image without a Dockerfile. `jibDockerBuild` loads it into local Docker.
        extensions.configure<JibExtension> {
            from.image = BASE_IMAGE
            to.image = "yeahbuddy-$name"
            container.mainClass = KTOR_MAIN
        }
    }

    private companion object {
        const val KTOR_MAIN = "io.ktor.server.netty.EngineMain"
        const val BASE_IMAGE = "eclipse-temurin:21-jre"
    }
}
