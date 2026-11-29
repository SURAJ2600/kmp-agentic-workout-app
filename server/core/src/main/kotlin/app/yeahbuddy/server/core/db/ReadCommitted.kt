package app.yeahbuddy.server.core.db

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection

/** A transaction on the IO pool with READ COMMITTED set explicitly: a pool or library change must not switch it. */
suspend fun <T> Database.readCommitted(block: JdbcTransaction.() -> T): T = withContext(Dispatchers.IO) {
    transaction(this@readCommitted, transactionIsolation = Connection.TRANSACTION_READ_COMMITTED) { block() }
}
