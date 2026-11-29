// M17: Android saves the data export to the public Downloads folder ("Saved to Downloads"). API 29+ uses MediaStore,
// which needs no permission; API 26–28 would need WRITE_EXTERNAL_STORAGE, so there the screen asks the user where to
// save with the system's "Save as" (Storage Access Framework) instead.
package app.yeahbuddy.android.privacy

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import app.yeahbuddy.privacy.ExportFile
import app.yeahbuddy.privacy.ExportFileSaver
import app.yeahbuddy.privacy.ExportSaveOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

class DownloadsExportSaver(private val context: Context) : ExportFileSaver {
    override suspend fun save(file: ExportFile): ExportSaveOutcome = if (Build.VERSION.SDK_INT <
        Build.VERSION_CODES.Q
    ) {
        ExportSaveOutcome.NEEDS_PICKER
    } else {
        withContext(Dispatchers.IO) {
            try {
                if (insert(file)) ExportSaveOutcome.SAVED else ExportSaveOutcome.FAILED
            } catch (ignored: IOException) {
                ExportSaveOutcome.FAILED
            } catch (ignored: SecurityException) {
                ExportSaveOutcome.FAILED
            }
        }
    }

    // Written while IS_PENDING = 1, so no other app sees a half-written file; published (0) once complete.
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun insert(file: ExportFile): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.fileName)
            put(MediaStore.Downloads.MIME_TYPE, JSON)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        val written = resolver.openOutputStream(uri)?.use { it.write(file.bytes) } != null
        if (written) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } else {
            resolver.delete(uri, null, null)
        }
        return written
    }

    private companion object {
        const val JSON = "application/json"
    }
}
