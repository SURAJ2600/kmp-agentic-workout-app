// Postgres access: Flyway migrations (as the schema owner) -> HikariCP pool (as the service's own role) -> Exposed.
// Two logins on purpose (least privilege): app_owner may change tables, app_api may only read/write rows.
// Created once at startup in Application.module(); closed when the server stops.
package app.yeahbuddy.server.core.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

class Database private constructor(private val dataSource: HikariDataSource) : AutoCloseable {

    val exposed: ExposedDatabase = ExposedDatabase.connect(dataSource)

    /**
     * True if Postgres answers on a pooled connection (JDBC `isValid`, which sends a tiny query like `SELECT 1`).
     * JDBC blocks, so we hop onto the IO thread pool.
     */
    suspend fun isUp(): Boolean = withContext(Dispatchers.IO) {
        runCatching { dataSource.connection.use { it.isValid(VALID_TIMEOUT_SECONDS) } }.getOrDefault(false)
    }

    override fun close() = dataSource.close()

    companion object {
        private const val MAX_POOL_SIZE = 5 // small on purpose: managed Postgres plans cap connections
        private const val VALID_TIMEOUT_SECONDS = 2

        // How long a caller waits for a pooled connection. Hikari's default is 30 s; with the DB down /readyz
        // would hang that long, longer than a load balancer's health check waits.
        private const val CONNECTION_TIMEOUT_MS = 3_000L

        /** Runs pending migrations as [migrate] (the schema owner), then opens the pool as [app]. */
        fun connect(app: DbConfig, migrate: DbConfig): Database {
            // Flyway gets its own short-lived connection, closed once migrate() returns, so the owner login is
            // never kept in the long-lived pool. initSql (e.g. `SET ROLE app_owner` on Cloud SQL) makes every
            // new table owned by the owner role even when the migrate login is a different user.
            Flyway.configure()
                .dataSource(migrate.url, migrate.user, migrate.password)
                .apply { migrate.initSql?.let { initSql(it) } }
                .locations("classpath:db/migration") // the V*.sql files from :server:migrations
                .load()
                .migrate()

            return open(app)
        }

        /** Opens a pool as [app] WITHOUT migrating: a second login next to [connect]'s (the worker's app_privacy). */
        fun open(app: DbConfig): Database = Database(HikariDataSource(poolConfig(app)))

        internal fun poolConfig(app: DbConfig) = HikariConfig().apply {
            jdbcUrl = app.url
            username = app.user
            password = app.password
            maximumPoolSize = MAX_POOL_SIZE
            connectionTimeout = CONNECTION_TIMEOUT_MS
            // GDPR: Postgres' error detail repeats the failing row ("Failing row contains (...)"), health data
            // included, and an unhandled error is logged. The driver leaves it out; the constraint name stays.
            // Set here, not in DB_URL, so every environment's URL gets it.
            addDataSourceProperty("logServerErrorDetail", "false")
        }
    }
}
