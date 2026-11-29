// iOS implementations: Darwin (NSURLSession) for HTTP, NativeSqliteDriver for SQLite, NSUserDefaults for settings,
// the Keychain for secrets, UIDevice/NSLocale for device facts, the bundled catalog snapshot from the app bundle.
package app.yeahbuddy.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import app.yeahbuddy.catalog.BundleCatalogSnapshot
import app.yeahbuddy.catalog.CatalogSnapshotSource
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.platform.DeviceInfo
import app.yeahbuddy.platform.IosDeviceInfo
import app.yeahbuddy.platform.IosWeekStart
import app.yeahbuddy.platform.WeekStart
import app.yeahbuddy.security.SecureStore
import app.yeahbuddy.security.keychainSecureStore
import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import org.koin.dsl.module
import platform.Foundation.NSUserDefaults

internal actual val platformModule = module {
    single<HttpClientEngine> { Darwin.create() }
    single<SqlDriver> { NativeSqliteDriver(YeahBuddyDatabase.Schema, "yeahbuddy.db") }
    single<Settings> { NSUserDefaultsSettings(NSUserDefaults.standardUserDefaults) }
    single<SecureStore> { keychainSecureStore() }
    single<DeviceInfo> { IosDeviceInfo }
    single<CatalogSnapshotSource> { BundleCatalogSnapshot }
    single<WeekStart> { IosWeekStart }
}
