// The app login and the migration (owner) login are read separately from application.conf.
package app.yeahbuddy.server.core.db

import io.ktor.server.config.MapApplicationConfig
import kotlin.test.Test
import kotlin.test.assertEquals

class DbConfigTest {

    private val appOnly = arrayOf(
        "db.url" to "jdbc:postgresql://localhost:5432/yeahbuddy",
        "db.user" to "app_api",
        "db.password" to "api_pw",
    )

    @Test
    fun migrationFrom_readsOwnerLoginAndInitSql() {
        val config = MapApplicationConfig(
            *appOnly,
            "db.migrate.user" to "app_owner",
            "db.migrate.password" to "owner_pw",
            "db.migrate.initSql" to "SET ROLE app_owner",
        )

        assertEquals(DbConfig("jdbc:postgresql://localhost:5432/yeahbuddy", "app_api", "api_pw"), DbConfig.from(config))
        assertEquals(
            DbConfig("jdbc:postgresql://localhost:5432/yeahbuddy", "app_owner", "owner_pw", "SET ROLE app_owner"),
            DbConfig.migrationFrom(config),
        )
    }

    @Test
    fun migrationFrom_withoutMigrateBlock_usesAppLogin_andBlankInitSqlIsNone() {
        val config = MapApplicationConfig(*appOnly, "db.migrate.initSql" to "  ")

        assertEquals(DbConfig.from(config), DbConfig.migrationFrom(config))
    }

    @Test
    fun pool_givesUpOnANewConnectionWithin3Seconds_soReadyzAnswersFastWhenDbIsDown() {
        val pool = Database.poolConfig(DbConfig("jdbc:postgresql://localhost:5432/yeahbuddy", "app_api", "api_pw"))

        assertEquals(3_000, pool.connectionTimeout) // Hikari's default is 30 s
    }

    @Test
    fun pool_turnsOffServerErrorDetail_soConstraintErrorsDontCarryRowValues() {
        val pool = Database.poolConfig(DbConfig("jdbc:postgresql://localhost:5432/yeahbuddy", "app_api", "api_pw"))

        assertEquals("false", pool.dataSourceProperties.getProperty("logServerErrorDetail"))
    }
}
