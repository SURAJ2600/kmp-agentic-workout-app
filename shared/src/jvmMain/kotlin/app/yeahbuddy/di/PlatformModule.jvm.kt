// JVM implementations (used by tests and anything on a desktop/server JVM): CIO for HTTP,
// an in-memory SQLite database via JDBC, in-memory settings and secrets.
package app.yeahbuddy.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.yeahbuddy.catalog.CatalogSnapshotSource
import app.yeahbuddy.catalog.NoCatalogSnapshot
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.platform.DeviceInfo
import app.yeahbuddy.platform.JvmDeviceInfo
import app.yeahbuddy.platform.JvmWeekStart
import app.yeahbuddy.platform.WeekStart
import app.yeahbuddy.security.SecureStore
import app.yeahbuddy.security.SettingsSecureStore
import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import org.koin.dsl.module

internal actual val platformModule = module {
    single<HttpClientEngine> { CIO.create() }
    single<SqlDriver> {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { YeahBuddyDatabase.Schema.create(it) }
    }
    single<Settings> { MapSettings() } // in memory: the JVM target only runs tests and the server
    single<SecureStore> { SettingsSecureStore(MapSettings()) }
    single<DeviceInfo> { JvmDeviceInfo }
    single<CatalogSnapshotSource> { NoCatalogSnapshot }
    single<WeekStart> { JvmWeekStart }
}
