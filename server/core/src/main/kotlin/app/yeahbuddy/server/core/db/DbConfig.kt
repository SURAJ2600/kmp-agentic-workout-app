// Where and as whom to connect to Postgres, read from the `db { ... }` block of application.conf.
package app.yeahbuddy.server.core.db

import io.ktor.server.config.ApplicationConfig

data class DbConfig(
    val url: String,
    val user: String,
    val password: String,
    /** SQL run on each new connection before anything else (Flyway only), e.g. `SET ROLE app_owner`. */
    val initSql: String? = null,
) {
    companion object {
        /** The service's own least-privilege login (`db.user`, e.g. app_api). */
        fun from(config: ApplicationConfig) = DbConfig(
            url = config.property("db.url").getString(),
            user = config.property("db.user").getString(),
            password = config.property("db.password").getString(),
        )

        /** The schema owner Flyway migrates as (`db.migrate.*`, e.g. app_owner); falls back to the app login. */
        fun migrationFrom(config: ApplicationConfig): DbConfig {
            val app = from(config)
            return DbConfig(
                url = app.url,
                user = config.propertyOrNull("db.migrate.user")?.getString() ?: app.user,
                password = config.propertyOrNull("db.migrate.password")?.getString() ?: app.password,
                initSql = config.propertyOrNull("db.migrate.initSql")?.getString()?.ifBlank { null },
            )
        }
    }
}
