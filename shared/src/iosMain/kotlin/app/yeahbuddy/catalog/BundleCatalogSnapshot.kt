// iOS: the snapshot is a resource of the app bundle (iosApp/project.yml copies shared/catalog/ into it).
package app.yeahbuddy.catalog

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSBundle
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile

internal object BundleCatalogSnapshot : CatalogSnapshotSource {
    @OptIn(ExperimentalForeignApi::class)
    override suspend fun read(): String? {
        val path = NSBundle.mainBundle.pathForResource(
            CATALOG_SNAPSHOT_FILE.substringBeforeLast('.'),
            ofType = CATALOG_SNAPSHOT_FILE.substringAfterLast('.'),
        ) ?: return null // a build without the file: the library starts empty and fills on the first refresh
        return NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
    }
}
