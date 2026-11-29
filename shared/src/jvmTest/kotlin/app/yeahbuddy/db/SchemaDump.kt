// Reads an in-memory SQLite database back as plain strings, so migration tests can compare a migrated phone with a
// fresh install and look at rows without generated query classes.
package app.yeahbuddy.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver

/** Each row of [sql] as its first [columns] values joined by "|". */
fun JdbcSqliteDriver.rows(sql: String, columns: Int): List<String> = executeQuery(
    identifier = null,
    sql = sql,
    mapper = { cursor ->
        val rows = mutableListOf<String>()
        while (cursor.next().value) rows += (0 until columns).joinToString("|") { cursor.getString(it).orEmpty() }
        QueryResult.Value(rows)
    },
    parameters = 0,
).value

/** Every table and index with its columns (name, type, not null, default, pk) — what "same schema" means here. */
fun JdbcSqliteDriver.schema(): List<String> =
    rows("SELECT type, name FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' ORDER BY name", 2).flatMap { entry ->
        val (type, name) = entry.split('|')
        if (type == "table") listOf(entry) + rows("PRAGMA table_info($name)", TABLE_INFO_COLUMNS) else listOf(entry)
    }

/** A database a fresh install gets. */
fun freshDriver(): JdbcSqliteDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also {
    YeahBuddyDatabase.Schema.create(it)
}

private const val TABLE_INFO_COLUMNS = 6 // cid, name, type, notnull, dflt_value, pk
