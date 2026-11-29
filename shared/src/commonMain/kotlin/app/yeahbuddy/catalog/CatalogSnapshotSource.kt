// The catalog compiled into the app (shared/catalog/catalog-snapshot.json, exported by tools/catalog-import): the
// library works on the very first start and offline. Android reads it from its assets, iOS from the app bundle.
package app.yeahbuddy.catalog

fun interface CatalogSnapshotSource {
    /** The snapshot's JSON (a `CatalogDeltaDto`), or null when this build has none. */
    suspend fun read(): String?
}

/** Builds without a bundled snapshot (JVM: tests and the server). */
object NoCatalogSnapshot : CatalogSnapshotSource {
    override suspend fun read(): String? = null
}

/** The file name on both platforms (Android asset, iOS bundle resource). */
const val CATALOG_SNAPSHOT_FILE = "catalog-snapshot.json"
