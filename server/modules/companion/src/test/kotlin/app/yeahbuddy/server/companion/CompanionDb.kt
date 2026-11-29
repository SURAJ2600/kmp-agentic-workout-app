// One migrated Postgres (Testcontainers) for the companion ITs, started once per test JVM and shared, so each IT
// class doesn't pay for its own container. Queries under test run as app_api like production; setup SQL runs as the
// container's owner. Every test makes fresh user ids, so tests never clean up and order doesn't matter.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.server.ai.AccessPolicy
import app.yeahbuddy.server.ai.AiProvider
import app.yeahbuddy.server.ai.AiRepository
import app.yeahbuddy.server.ai.DefaultAiGateway
import app.yeahbuddy.server.ai.FakeAiProvider
import app.yeahbuddy.server.ai.KillSwitches
import app.yeahbuddy.server.ai.SpendGuard
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.time.Clock
import java.util.UUID

object CompanionDb {
    const val COACH = "0193a000-0000-7000-8000-000000000001"
    const val FRIEND = "0193a000-0000-7000-8000-000000000002" // hype_friend before V015
    const val DRILL = "0193a000-0000-7000-8000-000000000004"

    val postgres: PostgreSQLContainer by lazy { TestPostgres.container().apply { start() } }

    const val COACH_MODEL = "local/coach"
    const val BACKUP_MODEL = "local/coach-backup"
    const val MEMORY_MODEL = "local/memory"

    /** The API's pool (app_api), migrated by the real SQL on first use; chat and memory_upkeep route to the fake. */
    val db: Database by lazy {
        Database.connect(app = postgres.api(), migrate = postgres.owner()).also {
            owner(
                """
                INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source) VALUES
                    ('$COACH_MODEL', 0, 0, 'manual'), ('$BACKUP_MODEL', 0, 0, 'manual'),
                    ('$MEMORY_MODEL', 0, 0, 'manual');
                INSERT INTO ai.model_routes (task, primary_model, fallback_model, max_output_tokens, max_cost_micros)
                VALUES ('chat', '$COACH_MODEL', '$BACKUP_MODEL', 600, 10000),
                    ('memory_upkeep', '$MEMORY_MODEL', NULL, 800, 10000);
                """,
            )
        }
    }

    /** The real gateway (kill switches, spend guard, ai_calls rows) over [provider] (the scripted fake by default). */
    fun gateway(provider: AiProvider = FakeAiProvider(), access: AccessPolicy = AllowAll) = DefaultAiGateway(
        repository = AiRepository(db.exposed),
        killSwitches = KillSwitches(db.exposed),
        spendGuard = SpendGuard(db.exposed, Clock.systemUTC()),
        access = access,
        provider = provider,
    )

    fun <T> asOwner(block: (Connection) -> T): T = postgres.connectAs(postgres.username, postgres.password, block)

    fun owner(sql: String) = asOwner { it.run(sql) }

    fun ownerInt(sql: String) = asOwner { it.queryInt(sql) }

    fun <T> asApi(block: (Connection) -> T): T = postgres.connectAs("app_api", TestPostgres.API_PASSWORD, block)

    /** Logs in as one of the other roles (app_admin, app_privacy, app_readonly). */
    fun <T> asRole(role: String, block: (Connection) -> T): T =
        postgres.connectAs(role, TestPostgres.ROLE_PASSWORD, block)

    /** A new account row; with [consent], a current health_ai grant. Guests get no row (they can't reach SQL). */
    fun newUser(
        prefix: String = "u",
        consent: Boolean = true,
        timezone: String = "UTC",
        units: String = "kg",
    ): VerifiedUser {
        db // migrate first
        val uid = "$prefix-${UUID.randomUUID().toString().take(8)}"
        owner(
            "INSERT INTO identity.users (id, auth_provider, timezone, units) " +
                "VALUES ('$uid', 'password', '$timezone', '$units')",
        )
        if (consent) grantConsent(uid)
        return VerifiedUser(uid, "password", "$uid@example.test", emailVerified = true)
    }

    fun grantConsent(uid: String, version: String = HealthAiPolicy.VERSION, granted: Boolean = true) = owner(
        "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source, created_at) " +
            "VALUES ('${UUID.randomUUID()}', '$uid', 'health_ai', $granted, '$version', 'android', clock_timestamp())",
    )

    fun guest(): VerifiedUser = VerifiedUser("guest-${UUID.randomUUID().toString().take(8)}", "anonymous", null, false)

    /** A retired (inactive) persona; its key is random letters (the key CHECK allows only a-z and _). */
    fun inactivePersona(): UUID {
        val id = UUID.randomUUID()
        val key = "retired_" + (1..8).map { ('a'..'z').random() }.joinToString("")
        owner(
            "INSERT INTO companion.persona_presets " +
                "(id, key, name, description, system_prompt, sample_line, position, active) " +
                "VALUES ('$id', '$key', 'Old', 'Old', 'Old', 'Old line', " +
                "(SELECT max(position) + 1 FROM companion.persona_presets), false)",
        )
        return id
    }

    fun createCompanion(uid: String, persona: String = COACH) = owner(
        "INSERT INTO companion.companions (user_id, name, emoji, persona_preset_id) " +
            "VALUES ('$uid', 'Rex', '🦖', '$persona')",
    )
}
