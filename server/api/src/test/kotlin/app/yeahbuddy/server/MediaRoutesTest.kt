// /media/* serves the local media folder in local/dev only, and never anything outside it. No database needed.
package app.yeahbuddy.server

import app.yeahbuddy.server.core.AppConfig
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class MediaRoutesTest {

    @TempDir
    lateinit var tmp: Path

    private lateinit var mediaDir: Path
    private val image = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3)

    @BeforeTest
    fun files() {
        mediaDir = Files.createDirectories(tmp.resolve("media"))
        Files.createDirectories(mediaDir.resolve("exercises/barbell-row"))
        Files.write(mediaDir.resolve("exercises/barbell-row/0.jpg"), image)
        // A secret right next to the media folder: a path-traversal bug would reach it.
        Files.writeString(tmp.resolve("secret.txt"), "top secret")
        // Inside the folder but not server-made media paths (MediaPaths): never served either.
        Files.writeString(mediaDir.resolve(".env"), "top secret")
        Files.writeString(mediaDir.resolve("exercises/Secret.TXT"), "top secret")
    }

    private fun api(
        env: String?,
        dir: String? = mediaDir.toString(),
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        environment {
            config = MapApplicationConfig().apply {
                env?.let { put("app.env", it) }
                dir?.let { put("media.dir", it) }
            }
        }
        application {
            configureApi(
                AppConfig("1.0.0", "1.0.0", AppConfig.Links("https://t.invalid", "https://p.invalid", "mailto:s")),
                isDbUp = { true },
                auth = ApiAuth(FakeIdTokenVerifier(emptyMap()), AppCheckMode.OFF, { false }),
            )
        }
        block()
    }

    @Test
    fun given_local_or_dev_when_imageRequested_then_servedWithTypeAndCache_withoutSignIn() {
        for (env in listOf("local", "dev")) {
            api(env) {
                val response = client.get("/media/exercises/barbell-row/0.jpg")

                assertEquals(HttpStatusCode.OK, response.status, env)
                assertContentEquals(image, response.bodyAsBytes())
                assertEquals(ContentType.Image.JPEG.toString(), response.headers[HttpHeaders.ContentType])
                assertEquals("public, max-age=86400", response.headers[HttpHeaders.CacheControl])
            }
        }
    }

    @Test
    fun given_stagingProdOrUnset_when_imageRequested_then_404_routeNotMounted() {
        for (env in listOf("staging", "prod", null)) {
            api(env) {
                assertEquals(
                    HttpStatusCode.NotFound,
                    client.get("/media/exercises/barbell-row/0.jpg").status,
                    "env=$env",
                )
            }
        }
        api("local", dir = null) {
            assertEquals(HttpStatusCode.NotFound, client.get("/media/exercises/barbell-row/0.jpg").status)
        }
    }

    @Test
    fun given_traversalOrOddPaths_when_requested_then_404_andNothingOutsideTheFolderLeaks() = api("local") {
        val attempts = listOf(
            "/media/../secret.txt",
            "/media/%2e%2e/secret.txt",
            "/media/exercises/%2e%2e/%2e%2e/secret.txt",
            "/media/exercises/..%2f..%2fsecret.txt",
            "/media/%2fetc%2fpasswd",
            "/media/exercises%5c..%5c..%5csecret.txt",
            "/media/.env",
            "/media/exercises/Secret.TXT",
            "/media/exercises", // a folder, not a file
            "/media/exercises/barbell-row/missing.jpg",
            "/media/",
        )
        for (path in attempts) {
            val response = client.get(path)
            assertEquals(HttpStatusCode.NotFound, response.status, path)
            assert(!response.bodyAsBytes().decodeToString().contains("top secret")) { path }
        }
    }
}
