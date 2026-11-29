// Plain JDBC inside an Exposed transaction, for the privacy jobs. Their SQL is written out in full on purpose: every
// statement shows which columns it reads (the export allow-list) and that it binds the user's id (hard delete).
// Values are always bound parameters (?), never pasted into the SQL text.
package app.yeahbuddy.server.worker.privacy

import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * One READ COMMITTED transaction that Exposed never re-runs on an SQL error (its default is 3 attempts): a job's
 * transaction may call Firebase or build a large file, and the job itself decides what a failure means.
 */
internal fun <T> Database.once(block: JdbcTransaction.() -> T): T =
    transaction(this, transactionIsolation = Connection.TRANSACTION_READ_COMMITTED) {
        maxAttempts = 1
        block()
    }

/** The JDBC connection under this Exposed transaction (same transaction, same locks). */
internal val JdbcTransaction.jdbc: Connection get() = connection.connection as Connection

internal fun Connection.update(sql: String, vararg args: Any?): Int = update(sql, args.asList())

internal fun Connection.update(sql: String, args: List<Any?>): Int = prepare(sql, args).use { it.executeUpdate() }

internal fun <T> Connection.query(sql: String, vararg args: Any?, map: (ResultSet) -> T): List<T> =
    prepare(sql, args.asList()).use { st ->
        st.executeQuery().use { rs -> buildList { while (rs.next()) add(map(rs)) } }
    }

/**
 * Calls [each] row by row, [fetchSize] rows per round trip: the driver keeps only that many in memory (Postgres
 * streams with a cursor because the transaction is not auto-commit).
 */
internal fun Connection.forEachRow(sql: String, vararg args: Any?, fetchSize: Int, each: (ResultSet) -> Unit) =
    prepare(sql, args.asList()).use { st ->
        st.fetchSize = fetchSize
        st.executeQuery().use { rs -> while (rs.next()) each(rs) }
    }

private fun Connection.prepare(sql: String, args: List<Any?>): PreparedStatement =
    prepareStatement(sql).apply { args.forEachIndexed { i, arg -> setObject(i + 1, arg) } }

/** ISO-8601 in UTC (`2026-11-27T10:15:30Z`), or null. */
internal fun ResultSet.instant(column: String): String? =
    getObject(column, OffsetDateTime::class.java)?.withOffsetSameInstant(ZoneOffset.UTC)?.toInstant()?.toString()

internal fun ResultSet.intOrNull(column: String): Int? = getInt(column).takeUnless { wasNull() }

internal fun ResultSet.doubleOrNull(column: String): Double? = getBigDecimal(column)?.toDouble()

internal fun ResultSet.list(column: String): List<String> =
    (getArray(column)?.array as? Array<*>)?.map { it.toString() }.orEmpty()

/** `pg_advisory_xact_lock(namespace, hashtext(uid))`: waits for the API's per-user lock of that kind, until commit. */
internal fun Connection.lockUser(namespace: Int, uid: String) {
    prepare("SELECT pg_advisory_xact_lock(?, hashtext(?))", listOf(namespace, uid)).use {
        it.executeQuery().close()
    }
}
