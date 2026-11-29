// The catalog stores an exercise's muscles as a JSON array ("[\"chest\",\"triceps\"]"); the history and workout
// reads decode it here, leniently: a missing catalog row or a broken value means no muscles, never a crash.
package app.yeahbuddy.catalog

import kotlinx.serialization.json.Json

private val musclesJson = Json { ignoreUnknownKeys = true }

/** A catalog muscles column → its names; null or unreadable → empty. */
internal fun decodeMuscles(json: String?): List<String> = json?.let {
    runCatching { musclesJson.decodeFromString<List<String>>(it) }.getOrNull()
}.orEmpty()
