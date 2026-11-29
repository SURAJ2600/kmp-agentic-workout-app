// Android implementations: OkHttp for HTTP, an on-disk SQLite file via AndroidSqliteDriver,
// SharedPreferences for settings, Keystore-encrypted prefs for secrets, Build/Locale for device facts, the bundled
// catalog snapshot from the app's assets.
// Needs an Android Context, which the app supplies with `androidContext(...)` when starting Koin.
package app.yeahbuddy.di

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.yeahbuddy.catalog.AssetCatalogSnapshot
import app.yeahbuddy.catalog.CatalogSnapshotSource
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.platform.AndroidDeviceInfo
import app.yeahbuddy.platform.AndroidWeekStart
import app.yeahbuddy.platform.DeviceInfo
import app.yeahbuddy.platform.WeekStart
import app.yeahbuddy.security.SecureStore
import app.yeahbuddy.security.keystoreSecureStore
import com.russhwolf.settings.Settings
import com.russhwolf.settings.SharedPreferencesSettings
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

internal actual val platformModule = module {
    single<HttpClientEngine> { OkHttp.create() }
    single<SqlDriver> { AndroidSqliteDriver(YeahBuddyDatabase.Schema, androidContext(), "yeahbuddy.db") }
    single<Settings> {
        SharedPreferencesSettings(androidContext().getSharedPreferences("yeahbuddy_settings", Context.MODE_PRIVATE))
    }
    single<SecureStore> { keystoreSecureStore(androidContext()) }
    single<DeviceInfo> { AndroidDeviceInfo }
    single<CatalogSnapshotSource> { AssetCatalogSnapshot(androidContext()) }
    single<WeekStart> { AndroidWeekStart }
}
