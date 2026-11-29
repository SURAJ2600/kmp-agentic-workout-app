// Global daily AI spend guard (System Design "Global spend guard", plan D1). Before each model attempt the gateway
// RESERVES its worst-case cost on today's ai.spend_days row; after the attempt it SETTLES: the real cost moves into
// spent and the reservation is released. Both steps are one SQL statement each, so 20 parallel calls near the limit
// can't all slip through ("check then write" in Kotlin would race).
//
//   reserve   granted only if spent + reserved + estimate <= limit (soft limit for background tasks, hard limit
//             for essential ones like chat; a null hard limit never blocks) -> no row back = blocked
//   settle    always (NonCancellable), on the day it was RESERVED, so a call crossing midnight UTC settles correctly
//   crash     between reserve and settle the money stays reserved for that day: the guard errs on the safe side
//
// READ COMMITTED, set explicitly (Exposed 1.6.1's Postgres default today, but a pool or library change must not flip
// it): a second UPDATE of the same day row waits for the first, re-checks the limit against the committed row and
// simply matches nothing. Under REPEATABLE READ it would fail with a serialization error instead.
package app.yeahbuddy.server.ai

import app.yeahbuddy.server.core.db.readCommitted
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.BooleanColumnType
import org.jetbrains.exposed.v1.core.IColumnType
import org.jetbrains.exposed.v1.core.LongColumnType
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.javatime.JavaLocalDateColumnType
import org.jetbrains.exposed.v1.jdbc.Database
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

/** Money held for one attempt on [day]; give it back to [SpendGuard.settle]. */
data class SpendReservation(val day: LocalDate, val estMicros: Long)

class SpendGuard(private val db: Database, private val clock: Clock) {

    private val log = LoggerFactory.getLogger(SpendGuard::class.java)
    private val lastWarnedDay = ConcurrentHashMap<String, LocalDate>() // tier -> day its first block was logged

    /** Reserves [estMicros] on today's (UTC) row, or returns null when that would pass the task's limit. */
    suspend fun reserve(estMicros: Long, essential: Boolean): SpendReservation? {
        require(estMicros >= 0) { "estimate must be >= 0" }
        val day = LocalDate.now(clock.withZone(ZoneOffset.UTC))
        val granted = db.readCommitted {
            exec(CREATE_DAY, listOf(dateArg(day)))
            exec(RESERVE, reserveArgs(day, estMicros, essential), StatementType.SELECT) { it.next() } == true
        }
        if (!granted) warnOncePerDay(if (essential) "hard" else "soft", day)
        return if (granted) SpendReservation(day, estMicros) else null
    }

    /** Moves the real cost into spent and releases the reservation; runs even if the caller was cancelled. */
    suspend fun settle(reservation: SpendReservation, actualMicros: Long) {
        require(actualMicros >= 0) { "actual cost must be >= 0" }
        withContext(NonCancellable) {
            db.readCommitted {
                val args = listOf(longArg(actualMicros), longArg(reservation.estMicros), dateArg(reservation.day))
                exec(SETTLE, args)
            }
        }
    }

    private fun warnOncePerDay(tier: String, day: LocalDate) {
        if (lastWarnedDay.put(tier, day) != day) log.warn("ai_spend_guard_engaged tier={} day={}", tier, day)
    }

    private companion object {
        // Bound parameters only (?), never values pasted into the SQL text.
        const val CREATE_DAY = "INSERT INTO ai.spend_days (day) VALUES (?) ON CONFLICT (day) DO NOTHING"
        const val RESERVE = """
            WITH lim AS (
                SELECT CASE WHEN ? THEN hard_limit_micros ELSE soft_limit_micros END AS micros FROM ai.spend_settings
            )
            UPDATE ai.spend_days d SET reserved_micros = d.reserved_micros + ?, updated_at = now()
            FROM lim
            WHERE d.day = ? AND (lim.micros IS NULL OR d.spent_micros + d.reserved_micros + ? <= lim.micros)
            RETURNING d.spent_micros, d.reserved_micros, lim.micros
        """
        const val SETTLE = """
            UPDATE ai.spend_days SET spent_micros = spent_micros + ?,
                reserved_micros = GREATEST(reserved_micros - ?, 0), updated_at = now()
            WHERE day = ?
        """

        fun reserveArgs(day: LocalDate, est: Long, essential: Boolean) =
            listOf(BooleanColumnType() to essential, longArg(est), dateArg(day), longArg(est))

        fun longArg(value: Long): Pair<IColumnType<*>, Any?> = LongColumnType() to value

        fun dateArg(day: LocalDate): Pair<IColumnType<*>, Any?> = JavaLocalDateColumnType() to day
    }
}
