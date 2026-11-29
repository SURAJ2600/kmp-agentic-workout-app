// MediaStore on the local disk (infra/local/media/, git-ignored) for local and dev runs. Every path is checked twice:
// MediaPaths (no "..", no leading "/") and, after resolving, that the file really is inside [root].
package app.yeahbuddy.server.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

class LocalDiskMediaStore(root: Path) : MediaStore {

    private val root: Path = root.toAbsolutePath().normalize()

    /** The file for [path] inside the media folder, or null if [path] is not a safe media path. */
    fun fileFor(path: String): Path? {
        if (!MediaPaths.isSafe(path)) return null
        return root.resolve(path).normalize().takeIf { it.startsWith(root) && it != root }
    }

    override suspend fun put(path: String, bytes: ByteArray, contentType: String) = withContext(Dispatchers.IO) {
        val file = requireFile(path)
        Files.createDirectories(file.parent)
        // Write next to it, then move: a reader never sees half a file.
        val temp = Files.createTempFile(file.parent, ".upload-", ".tmp")
        try {
            Files.write(temp, bytes)
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
        Unit
    }

    override suspend fun read(path: String): ByteArray? = withContext(Dispatchers.IO) {
        fileFor(path)?.takeIf { Files.isRegularFile(it) }?.let(Files::readAllBytes)
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        Files.deleteIfExists(requireFile(path))
        Unit
    }

    private fun requireFile(path: String): Path = requireNotNull(fileFor(path)) { "unsafe media path" }
}
