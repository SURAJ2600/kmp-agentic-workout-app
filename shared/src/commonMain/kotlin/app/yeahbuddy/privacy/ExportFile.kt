// M17: a downloaded data export (GET /v1/me/data-requests/{id}/file) and where each phone puts it: Android saves it
// to Downloads; iOS (and Android below API 29) hands it to the screen, which asks the user where to save it.
package app.yeahbuddy.privacy

/** The export's [bytes] (JSON) under [fileName], always one of our own names (see [safeName]). */
class ExportFile(val fileName: String, val bytes: ByteArray) {
    companion object {
        const val FALLBACK_NAME = "yeahbuddy-export.json"
        private val SAFE = Regex("[A-Za-z0-9._-]+")

        /**
         * The name from the server's `Content-Disposition` when it is a plain `….json` name, else [FALLBACK_NAME]: a
         * header we can't read never becomes a path (no slashes, no dot-dot names).
         */
        fun safeName(contentDisposition: String?): String {
            val name = contentDisposition?.substringAfter("filename=", "")?.trim()?.trim('"').orEmpty()
            return name.takeIf { SAFE.matches(it) && it.endsWith(".json") && !it.startsWith(".") } ?: FALLBACK_NAME
        }
    }
}

enum class ExportSaveOutcome {
    /** Saved where the user finds it ("Saved to Downloads"). */
    SAVED,

    /** This phone needs the user to choose a place: the store hands the file to the screen. */
    NEEDS_PICKER,

    FAILED,
}

/** Each app binds its own (Koin, a later module wins); the shared default asks the screen. */
fun interface ExportFileSaver {
    suspend fun save(file: ExportFile): ExportSaveOutcome
}

object PickerExportFileSaver : ExportFileSaver {
    override suspend fun save(file: ExportFile) = ExportSaveOutcome.NEEDS_PICKER
}
