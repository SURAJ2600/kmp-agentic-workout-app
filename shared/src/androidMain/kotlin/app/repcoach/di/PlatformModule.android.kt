// Android implementations: OkHttp for HTTP, an on-disk SQLite file via AndroidSqliteDriver,
// SharedPreferences for settings, Keystore-encrypted prefs for secrets, Build/Locale for device facts, the bundled
// catalog snapshot from the app's assets.
// Needs an Android Context, which the app supplies with `androidContext(...)` when starting Koin.
package app.repcoach.di

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.repcoach.catalog.AssetCatalogSnapshot
import app.repcoach.catalog.CatalogSnapshotSource
import app.repcoach.db.RepcoachDatabase
import app.repcoach.platform.AndroidDeviceInfo
import app.repcoach.platform.AndroidWeekStart
import app.repcoach.platform.DeviceInfo
import app.repcoach.platform.WeekStart
import app.repcoach.security.SecureStore
import app.repcoach.security.keystoreSecureStore
import com.russhwolf.settings.Settings
import com.russhwolf.settings.SharedPreferencesSettings
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

internal actual val platformModule = module {
    single<HttpClientEngine> { OkHttp.create() }
    single<SqlDriver> { AndroidSqliteDriver(RepcoachDatabase.Schema, androidContext(), "repcoach.db") }
    single<Settings> {
        SharedPreferencesSettings(androidContext().getSharedPreferences("repcoach_settings", Context.MODE_PRIVATE))
    }
    single<SecureStore> { keystoreSecureStore(androidContext()) }
    single<DeviceInfo> { AndroidDeviceInfo }
    single<CatalogSnapshotSource> { AssetCatalogSnapshot(androidContext()) }
    single<WeekStart> { AndroidWeekStart }
}
