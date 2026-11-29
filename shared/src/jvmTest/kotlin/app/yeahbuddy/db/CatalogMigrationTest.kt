// Dev phones already have schema v1 (the workout table only). Migration 1 → 2 must add the catalog tables and keep
// every workout row. (verifyMigrations checks at build time that the migrated schema equals the .sq files.)
// Migration 2 → 3 then replaces that placeholder table: see TrainingMigrationTest.
package app.yeahbuddy.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals

class CatalogMigrationTest {

    @Test
    fun given_v1DatabaseWithAWorkout_when_migratedToV2_then_catalogUsable_andWorkoutKept() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(
            null,
            "CREATE TABLE workout (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, " +
                "started_at INTEGER NOT NULL, finished_at INTEGER)",
            0,
        )
        driver.execute(null, "INSERT INTO workout VALUES ('w1', 'Push day', 1000, NULL)", 0)

        YeahBuddyDatabase.Schema.migrate(driver, oldVersion = 1, newVersion = 2)

        val db = YeahBuddyDatabase(driver)
        val workoutName = driver.executeQuery(
            identifier = null,
            sql = "SELECT name FROM workout WHERE id = 'w1'",
            mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null) },
            parameters = 0,
        ).value
        assertEquals("Push day", workoutName)
        db.catalogQueries.saveState(version = 3, etag = null)
        assertEquals(3, db.catalogQueries.state().executeAsOne().version)
        assertEquals(0, db.catalogQueries.countVisible().executeAsOne())
    }
}
