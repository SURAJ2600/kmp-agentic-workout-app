// Android: the snapshot is an app asset (androidApp adds shared/catalog/ as an assets folder).
package app.yeahbuddy.catalog

import android.content.Context
import java.io.FileNotFoundException

internal class AssetCatalogSnapshot(private val context: Context) : CatalogSnapshotSource {
    override suspend fun read(): String? = try {
        context.assets.open(CATALOG_SNAPSHOT_FILE).bufferedReader().use { it.readText() }
    } catch (ignored: FileNotFoundException) {
        null // a build without the file: the library starts empty and fills on the first refresh
    }
}
