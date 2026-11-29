// iOS implementations: Darwin (NSURLSession) for HTTP, NativeSqliteDriver for SQLite, NSUserDefaults for settings,
// the Keychain for secrets, UIDevice/NSLocale for device facts, the bundled catalog snapshot from the app bundle.
package app.repcoach.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import app.repcoach.catalog.BundleCatalogSnapshot
import app.repcoach.catalog.CatalogSnapshotSource
import app.repcoach.db.RepcoachDatabase
import app.repcoach.platform.DeviceInfo
import app.repcoach.platform.IosDeviceInfo
import app.repcoach.platform.IosWeekStart
import app.repcoach.platform.WeekStart
import app.repcoach.security.SecureStore
import app.repcoach.security.keychainSecureStore
import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import org.koin.dsl.module
import platform.Foundation.NSUserDefaults

internal actual val platformModule = module {
    single<HttpClientEngine> { Darwin.create() }
    single<SqlDriver> { NativeSqliteDriver(RepcoachDatabase.Schema, "repcoach.db") }
    single<Settings> { NSUserDefaultsSettings(NSUserDefaults.standardUserDefaults) }
    single<SecureStore> { keychainSecureStore() }
    single<DeviceInfo> { IosDeviceInfo }
    single<CatalogSnapshotSource> { BundleCatalogSnapshot }
    single<WeekStart> { IosWeekStart }
}
