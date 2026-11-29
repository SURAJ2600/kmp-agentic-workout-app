// Where exercise images live. The database and the apps only ever store a relative media path such as
// "exercises/barbell-row/0.jpg"; the URL is the environment's media base URL + that path. Locally the files sit on
// disk (LocalDiskMediaStore, served by the API's /media/* in local/dev only); in the cloud a bucket behind a CDN takes
// over (GcsMediaStore, M19) without any row changing.
package app.yeahbuddy.server.catalog

interface MediaStore {
    /** Saves [bytes] at [path], replacing whatever was there. */
    suspend fun put(path: String, bytes: ByteArray, contentType: String)

    /** The file at [path], or null if there is none. */
    suspend fun read(path: String): ByteArray?

    /** Removes the file at [path]; a missing file is fine. */
    suspend fun delete(path: String)
}

/**
 * Media paths are made by the server, never taken as-is from a user: lowercase letters, digits, '.', '_' and '-'
 * in '/'-separated segments, e.g. "exercises/barbell-row/0.jpg". That rules out "..", absolute paths, backslashes
 * and empty segments, so a path can never point outside the media folder or bucket.
 */
object MediaPaths {
    private val SAFE = Regex("[a-z0-9_-][a-z0-9._-]*(/[a-z0-9_-][a-z0-9._-]*)*")
    private const val MAX_LENGTH = 512

    fun isSafe(path: String): Boolean = path.length <= MAX_LENGTH && SAFE.matches(path)

    fun requireSafe(path: String): String = path.also { require(isSafe(it)) { "unsafe media path" } }
}
