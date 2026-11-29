// Proves the dev source set (server/api/src/dev) never reaches the container image. The build passes Jib's exact
// classpath (main classes + resources + runtimeClasspath) as -Dyb.imageClasspath; this test loads ONLY that, the way
// the image's JVM would, and looks for the dev code. Like checking a release APK doesn't contain dev-flavor classes.
package app.yeahbuddy.server

import app.yeahbuddy.server.ai.DevAiExtension
import java.io.File
import java.net.URLClassLoader
import java.util.ServiceLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DevCodeAbsentFromImageTest {

    private val devPolicy = "app.yeahbuddy.server.dev.DevAllowAllAccessPolicy"
    private val serviceFile = "META-INF/services/${DevAiExtension::class.java.name}"

    private fun imageClassLoader(): URLClassLoader {
        val classpath = System.getProperty("yb.imageClasspath")
            ?: error("yb.imageClasspath not set: run through Gradle (:server:api:test)")
        val urls = classpath.split(File.pathSeparator).filter { it.isNotBlank() }.map { File(it).toURI().toURL() }
        // Parent = platform loader (the JDK only), so nothing leaks in from the test's own classpath.
        return URLClassLoader(urls.toTypedArray(), ClassLoader.getPlatformClassLoader())
    }

    @Test
    fun `the image classpath has the server but no dev code`() {
        imageClassLoader().use { image ->
            // The classpath is real: the server's entry module and the AI seam are there.
            Class.forName("app.yeahbuddy.server.ApplicationKt", false, image)
            val seam = Class.forName(DevAiExtension::class.java.name, false, image)

            assertFailsWith<ClassNotFoundException> { Class.forName(devPolicy, false, image) }
            assertEquals(emptyList(), image.getResources(serviceFile).toList(), "no service registration")
            assertEquals(emptyList(), ServiceLoader.load(seam, image).toList(), "ServiceLoader finds nothing")
        }
    }

    @Test
    fun `control - the test classpath does have the dev code`() {
        Class.forName(devPolicy)
        val found = ServiceLoader.load(DevAiExtension::class.java).map { it::class.java.name }

        assertEquals(listOf("app.yeahbuddy.server.dev.DevAi"), found)
        assertTrue(javaClass.classLoader.getResources(serviceFile).hasMoreElements())
    }
}
