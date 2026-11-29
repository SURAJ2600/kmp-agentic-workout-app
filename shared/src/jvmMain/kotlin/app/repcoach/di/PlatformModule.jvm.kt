// JVM implementations (used by tests and anything on a desktop/server JVM): CIO for HTTP,
// an in-memory SQLite database via JDBC, in-memory settings and secrets.
package app.repcoach.di

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.repcoach.catalog.CatalogSnapshotSource
import app.repcoach.catalog.NoCatalogSnapshot
import app.repcoach.db.RepcoachDatabase
import app.repcoach.platform.DeviceInfo
import app.repcoach.platform.JvmDeviceInfo
import app.repcoach.platform.JvmWeekStart
import app.repcoach.platform.WeekStart
import app.repcoach.security.SecureStore
import app.repcoach.security.SettingsSecureStore
import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import org.koin.dsl.module

internal actual val platformModule = module {
    single<HttpClientEngine> { CIO.create() }
    single<SqlDriver> {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { RepcoachDatabase.Schema.create(it) }
    }
    single<Settings> { MapSettings() } // in memory: the JVM target only runs tests and the server
    single<SecureStore> { SettingsSecureStore(MapSettings()) }
    single<DeviceInfo> { JvmDeviceInfo }
    single<CatalogSnapshotSource> { NoCatalogSnapshot }
    single<WeekStart> { JvmWeekStart }
}
