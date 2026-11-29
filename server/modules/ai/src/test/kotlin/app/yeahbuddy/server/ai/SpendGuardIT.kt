// The spend guard against a REAL Postgres (Testcontainers, migrated by the real SQL), as app_api like in production.
// Every test uses its own day (fixed clock), so the rows of one test never count against another. The limits live
// in the one ai.spend_settings row; each test sets the ones it needs as the schema owner.
// Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.ai

import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.DatabaseConfig
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

@Testcontainers(disabledWithoutDocker = true)
class SpendGuardIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var apiDb: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            apiDb = Database.connect(app = postgres.api(), migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = apiDb.close()
    }

    private fun guardOn(day: LocalDate, db: ExposedDatabase = apiDb.exposed) =
        SpendGuard(db, Clock.fixed(day.atTime(23, 59).toInstant(ZoneOffset.UTC), ZoneOffset.UTC))

    private fun setLimits(soft: Long, hard: Long?) = postgres.connectAs(postgres.username, postgres.password) {
        it.run("UPDATE ai.spend_settings SET soft_limit_micros = $soft, hard_limit_micros = $hard")
    }

    private fun column(day: LocalDate, column: String): Int = postgres.connectAs(postgres.username, postgres.password) {
        it.queryInt("SELECT coalesce((SELECT $column FROM ai.spend_days WHERE day = DATE '$day'), -1)")
    }

    private fun spent(day: LocalDate) = column(day, "spent_micros")

    private fun reserved(day: LocalDate) = column(day, "reserved_micros")

    @Test
    fun concurrentReserves_nearTheLimit_grantExactlyWhatFits() =
        assertTwentyParallelReservesGrantFive(LocalDate.of(2026, 1, 1), apiDb.exposed)

    @Test
    fun concurrentReserves_stayExact_evenWhenTheConnectionDefaultsToRepeatableRead() {
        // Exposed 1.6.1 already defaults to READ COMMITTED on Postgres; the guard pins it anyway, so a library
        // upgrade or a pool setting that switches the default can't turn the race into serialization errors.
        // Retries off: Exposed re-runs a failed transaction by default, which would hide those errors here.
        val config = DatabaseConfig {
            defaultIsolationLevel = Connection.TRANSACTION_REPEATABLE_READ
            defaultMaxAttempts = 1
        }
        val repeatableRead = ExposedDatabase.connect(
            url = postgres.jdbcUrl,
            user = "app_api",
            password = TestPostgres.API_PASSWORD,
            databaseConfig = config,
        )
        assertTwentyParallelReservesGrantFive(LocalDate.of(2026, 1, 9), repeatableRead)
    }

    private fun assertTwentyParallelReservesGrantFive(day: LocalDate, db: ExposedDatabase) = runBlocking<Unit> {
        setLimits(soft = 5_000, hard = 5_000)
        val guard = guardOn(day, db)

        val results = (1..20).map {
            async(Dispatchers.IO) { runCatching { guard.reserve(1_000, essential = false) } }
        }.awaitAll()

        assertEquals(emptyList(), results.mapNotNull { it.exceptionOrNull()?.toString() }, "no call may fail")
        assertEquals(5, results.count { it.getOrNull() != null })
        assertEquals(5_000, reserved(day))
        assertEquals(0, spent(day))
    }

    @Test
    fun settle_movesTheReservationIntoSpent_andSpentCountsAgainstTheLimit() = runBlocking<Unit> {
        setLimits(soft = 1_000, hard = null)
        val day = LocalDate.of(2026, 1, 2)
        val guard = guardOn(day)

        val reservation = assertNotNull(guard.reserve(1_000, essential = false))
        assertEquals(SpendReservation(day, 1_000), reservation)
        assertNull(guard.reserve(1, essential = false), "limit reached while reserved")

        guard.settle(reservation, actualMicros = 700)
        assertEquals(700, spent(day))
        assertEquals(0, reserved(day))
        assertNull(guard.reserve(301, essential = false))
        assertNotNull(guard.reserve(300, essential = false))
    }

    @Test
    fun settle_neverDrivesReservedBelowZero() = runBlocking<Unit> {
        setLimits(soft = 10_000, hard = null)
        val day = LocalDate.of(2026, 1, 3)
        val guard = guardOn(day)
        assertNotNull(guard.reserve(1_000, essential = false))

        guard.settle(SpendReservation(day, 5_000), actualMicros = 0)

        assertEquals(0, reserved(day))
    }

    @Test
    fun tiers_backgroundTasksStopAtSoft_chatStopsOnlyAtHard() = runBlocking<Unit> {
        setLimits(soft = 1_000, hard = 2_000)
        val guard = guardOn(LocalDate.of(2026, 1, 4))

        assertNotNull(guard.reserve(800, essential = false))
        assertNull(guard.reserve(300, essential = false), "1,100 > soft 1,000")
        assertNotNull(guard.reserve(300, essential = true), "1,100 <= hard 2,000")
        assertNotNull(guard.reserve(900, essential = true), "exactly 2,000 is allowed")
        assertNull(guard.reserve(1, essential = true), "2,001 > hard 2,000")
    }

    @Test
    fun noHardLimit_neverBlocksEssential_butSoftStillBlocksBackground() = runBlocking<Unit> {
        setLimits(soft = 1_000, hard = null)
        val guard = guardOn(LocalDate.of(2026, 1, 5))

        assertNotNull(guard.reserve(1_000_000_000, essential = true))
        assertNull(guard.reserve(1, essential = false))
    }

    @Test
    fun settle_afterMidnight_landsOnTheDayItWasReserved() = runBlocking<Unit> {
        setLimits(soft = 10_000, hard = null)
        val before = LocalDate.of(2026, 1, 6)
        val after = before.plusDays(1)
        val reservation = assertNotNull(guardOn(before).reserve(1_000, essential = false))

        guardOn(after).settle(reservation, actualMicros = 900)

        assertEquals(900, spent(before))
        assertEquals(0, reserved(before))
        assertEquals(-1, spent(after), "the next day's row is untouched (not even created)")
    }

    @Test
    fun loweringTheLimit_blocksTheNextReserveAtOnce() = runBlocking<Unit> {
        setLimits(soft = 10_000, hard = null)
        val day = LocalDate.of(2026, 1, 8)
        val guard = guardOn(day)
        assertNotNull(guard.reserve(3_000, essential = false))

        setLimits(soft = 2_000, hard = null)

        assertNull(guard.reserve(1, essential = false))
        assertEquals(3_000, reserved(day), "a blocked reserve holds nothing")
    }
}
