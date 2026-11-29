// LocalDiskMediaStore: files round-trip, and no path can ever reach outside the media folder.
package app.yeahbuddy.server.catalog

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class LocalDiskMediaStoreTest {

    @TempDir
    lateinit var dir: Path

    private val root by lazy { dir.resolve("media").also { Files.createDirectories(it) } }
    private val store by lazy { LocalDiskMediaStore(root) }

    private val unsafePaths = listOf(
        "",
        "../secret.txt",
        "exercises/../../secret.txt",
        "/etc/passwd",
        "exercises//0.jpg",
        "exercises\\0.jpg",
        ".hidden",
        "exercises/.",
        "Exercises/Row.JPG",
        "exercises/row/0.jpg/",
        "a".repeat(513),
    )

    @Test
    fun put_thenRead_returnsTheSameBytes_andCreatesFolders() = runTest {
        val bytes = byteArrayOf(1, 2, 3)

        store.put("exercises/barbell-row/0.jpg", bytes, "image/jpeg")

        assertContentEquals(bytes, store.read("exercises/barbell-row/0.jpg"))
        assertEquals(root.resolve("exercises/barbell-row/0.jpg"), store.fileFor("exercises/barbell-row/0.jpg"))
    }

    @Test
    fun put_replacesAnExistingFile_andLeavesNoTempFiles() = runTest {
        store.put("exercises/row/0.jpg", byteArrayOf(1), "image/jpeg")
        store.put("exercises/row/0.jpg", byteArrayOf(2), "image/jpeg")

        assertContentEquals(byteArrayOf(2), store.read("exercises/row/0.jpg"))
        assertEquals(
            listOf("0.jpg"),
            Files.list(root.resolve("exercises/row")).use { s ->
                s.map { it.fileName.toString() }.toList()
            },
        )
    }

    @Test
    fun delete_removesTheFile_andAMissingFileIsFine() = runTest {
        store.put("exercises/row/0.jpg", byteArrayOf(1), "image/jpeg")

        store.delete("exercises/row/0.jpg")
        store.delete("exercises/row/0.jpg")

        assertNull(store.read("exercises/row/0.jpg"))
    }

    @Test
    fun unsafePaths_areRejected_andNeverTouchTheDisk() = runTest {
        Files.writeString(dir.resolve("secret.txt"), "outside")

        unsafePaths.forEach { path ->
            assertFalse(MediaPaths.isSafe(path), path)
            assertNull(store.fileFor(path), path)
            assertNull(store.read(path), path)
            assertFailsWith<IllegalArgumentException>(path) { store.put(path, byteArrayOf(1), "image/jpeg") }
            assertFailsWith<IllegalArgumentException>(path) { store.delete(path) }
        }
        assertEquals("outside", Files.readString(dir.resolve("secret.txt")))
    }

    @Test
    fun readingAFolder_returnsNull() = runTest {
        store.put("exercises/row/0.jpg", byteArrayOf(1), "image/jpeg")

        assertNull(store.read("exercises/row"))
    }
}
