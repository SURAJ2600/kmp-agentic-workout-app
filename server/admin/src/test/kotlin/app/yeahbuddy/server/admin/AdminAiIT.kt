// AI admin pages (M09 S7): who may change what (super admin only, 403 otherwise), every change audited, a stale route
// edit is a 409, kill switches take a target state + reason, price refresh trusts nothing from OpenRouter, and the
// usage log masks user ids. The ai.* tables are shared by every test in this JVM: each test uses its own model ids
// (".../<run>-x") and its own UTC day for ai_calls rows (append-only: rows are only ever added, never cleaned up).
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.ai.KillSwitchRows
import app.yeahbuddy.server.ai.ModelPrices
import app.yeahbuddy.server.ai.ModelRoutes
import app.yeahbuddy.server.ai.SpendSettings
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.headersOf
import io.ktor.http.parameters
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.Timestamp
import java.sql.Types
import java.time.Instant
import kotlin.random.Random
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class AdminAiIT {

    private val h = AdminHarness()

    private fun model(name: String) = "yb-test/${h.run}-$name"

    private suspend fun HttpClient.post(path: String, session: TestSession, form: Parameters = Parameters.Empty) =
        submitForm(path, form) { write(session) }

    private suspend fun HttpClient.addPrice(session: TestSession, model: String, input: String = "0.50") = post(
        "/ai/prices",
        session,
        parameters {
            append("model", model)
            append("input_usd", input)
            append("output_usd", "3.00")
        },
    )

    private fun routeForm(primary: String, fallback: String?, updatedAt: String, cost: String = "0.01") = parameters {
        append("primary_model", primary)
        append("fallback_model", fallback.orEmpty())
        append("max_output_tokens", "800")
        append("max_cost_usd", cost)
        append("enabled", "on")
        append("updated_at", updatedAt)
        append("reason", "chat models for the demo")
    }

    private fun chatStamp(): String = h.sql {
        ModelRoutes.selectAll().where { ModelRoutes.task eq "chat" }.singleOrNull()?.get(ModelRoutes.updatedAt)
    }?.toString().orEmpty()

    private fun price(model: String) = h.sql {
        ModelPrices.selectAll().where { ModelPrices.model eq model }.singleOrNull()
    }

    private fun switchRow(key: String) =
        h.sql { KillSwitchRows.selectAll().where { KillSwitchRows.key eq key }.singleOrNull() }

    private fun assertRedirected(response: HttpResponse) {
        assertEquals(HttpStatusCode.Found, response.status, response.status.description)
        assertTrue(response.headers[HttpHeaders.Location].orEmpty().startsWith("/ai/models"))
    }

    @Test
    fun anAdmin_canReadBothPages_butEveryWriteIs403() = h.app { client ->
        val admin = h.signedIn(AdminRole.ADMIN)

        val models = client.get("/ai/models") { session(admin) }
        assertEquals(HttpStatusCode.OK, models.status)
        val page = models.bodyAsText()
        assertContains(page, "Routes per task")
        assertContains(page, "Whole companion")
        assertFalse(page.contains("Save route"), "an admin gets no edit forms")
        assertEquals(HttpStatusCode.OK, client.get("/ai/usage") { session(admin) }.status)

        val writes = listOf(
            "/ai/routes/chat",
            "/ai/prices",
            "/ai/prices/delete",
            "/ai/prices/refresh",
            "/ai/switches/companion",
            "/ai/spend",
        )
        writes.forEach { path ->
            assertEquals(HttpStatusCode.Forbidden, client.post(path, admin).status, path)
        }
        val companion = client.post(
            "/ai/switches/companion",
            admin,
            parameters {
                append("off", "true")
                append("reason", "not allowed")
            },
        )
        assertEquals(HttpStatusCode.Forbidden, companion.status)
        assertEquals(false, switchRow("companion")?.get(KillSwitchRows.isOff))
    }

    @Test
    fun aSuperAdmin_setsTheChatRoute_andItIsAudited() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        val (primary, fallback) = model("primary") to model("fallback")
        assertRedirected(client.addPrice(boss, primary))
        assertRedirected(client.addPrice(boss, fallback, input = "1.00"))

        assertRedirected(client.post("/ai/routes/chat", boss, routeForm(primary, fallback, chatStamp())))

        val route = h.sql { ModelRoutes.selectAll().where { ModelRoutes.task eq "chat" }.single() }
        assertEquals(primary, route[ModelRoutes.primaryModel])
        assertEquals(fallback, route[ModelRoutes.fallbackModel])
        assertEquals(10_000L, route[ModelRoutes.maxCostMicros]) // $0.01, parsed as BigDecimal
        assertEquals(800, route[ModelRoutes.maxOutputTokens])
        assertEquals(500_000L, price(primary)?.get(ModelPrices.inputMicrosPerMtok))
        assertEquals("manual", price(primary)?.get(ModelPrices.priceSource))
        assertEquals("chat models for the demo", h.audit("chat").last { it.first == "ai.route.update" }.second)
        assertEquals(listOf("ai.price.upsert"), h.audit(primary).map { it.first })
        val page = client.get("/ai/models") { session(boss) }.bodyAsText()
        assertContains(page, "$0.010")
        assertContains(page, "Chat fallback")

        // A used price can't be deleted (409); an unused one can.
        assertEquals(
            HttpStatusCode.Conflict,
            client.post("/ai/prices/delete", boss, parameters { append("model", primary) }).status,
        )
        val spare = model("spare")
        client.addPrice(boss, spare)
        assertRedirected(client.post("/ai/prices/delete", boss, parameters { append("model", spare) }))
        assertNull(price(spare))
    }

    @Test
    fun aRouteSavedAfterTheAdminOpenedIt_is409_andNothingChanges() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        val (a, b) = model("a") to model("b")
        client.addPrice(boss, a)
        client.addPrice(boss, b)
        assertRedirected(client.post("/ai/routes/chat", boss, routeForm(a, null, chatStamp())))
        val opened = chatStamp()
        assertRedirected(client.post("/ai/routes/chat", boss, routeForm(a, b, opened))) // someone else saves first

        val stale = client.post("/ai/routes/chat", boss, routeForm(b, null, opened, cost = "0.50"))

        assertEquals(HttpStatusCode.Conflict, stale.status)
        assertContains(stale.bodyAsText(), "Someone changed this route")
        val route = h.sql { ModelRoutes.selectAll().where { ModelRoutes.task eq "chat" }.single() }
        assertEquals(a, route[ModelRoutes.primaryModel])
        assertEquals(b, route[ModelRoutes.fallbackModel])
    }

    @Test
    fun badRouteAndPriceInput_is422() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        val known = model("known")
        client.addPrice(boss, known)

        val hostile = client.addPrice(boss, "evil/<script>")
        assertEquals(HttpStatusCode.UnprocessableEntity, hostile.status)
        assertContains(hostile.bodyAsText(), "Model id like vendor/model-name")
        assertNull(price("evil/<script>"))
        assertEquals(HttpStatusCode.UnprocessableEntity, client.addPrice(boss, model("neg"), input = "-1").status)
        assertEquals(
            HttpStatusCode.UnprocessableEntity,
            client.addPrice(boss, model("tiny"), input = "0.0000001").status,
        )

        val badRoutes = listOf(
            routeForm(known, known, chatStamp()), // fallback = primary
            routeForm(known, null, chatStamp(), cost = "1.01"), // over $1 a call
            routeForm(known, null, chatStamp(), cost = "0"), // under 1 micro
            routeForm(model("unpriced"), null, chatStamp()), // no price row
        )
        badRoutes.forEach { form ->
            assertEquals(HttpStatusCode.UnprocessableEntity, client.post("/ai/routes/chat", boss, form).status)
        }
        assertEquals(HttpStatusCode.NotFound, client.post("/ai/routes/dance", boss, routeForm(known, null, "")).status)
    }

    @Test
    fun killSwitch_needsAReasonToTurnOff_andSendsATargetState() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        val off = parameters {
            append("off", "true")
            append("reason", "provider outage")
        }

        val noReason = client.post("/ai/switches/task:photo", boss, parameters { append("off", "true") })
        assertEquals(HttpStatusCode.UnprocessableEntity, noReason.status)
        assertContains(noReason.bodyAsText(), "Give a reason")
        assertEquals(false, switchRow("task:photo")?.get(KillSwitchRows.isOff))

        // Clicking "Turn off" twice (two tabs, a double click) leaves it OFF: the form says the state it wants.
        assertRedirected(client.post("/ai/switches/task:photo", boss, off))
        assertRedirected(client.post("/ai/switches/task:photo", boss, off))
        val row = assertNotNull(switchRow("task:photo"))
        assertTrue(row[KillSwitchRows.isOff])
        assertEquals("provider outage", row[KillSwitchRows.reason])
        assertEquals(listOf("ai.kill_switch.set", "ai.kill_switch.set"), h.audit("task:photo").map { it.first })
        assertContains(client.get("/ai/models") { session(boss) }.bodyAsText(), "Off: provider outage")

        assertRedirected(client.post("/ai/switches/task:photo", boss, parameters { append("off", "false") }))
        assertEquals(false, switchRow("task:photo")?.get(KillSwitchRows.isOff))

        // A model switch has no seed row: the first change creates it (the key has a "/" in it).
        val modelKey = "model:${model("flaky")}"
        assertRedirected(client.post("/ai/switches/$modelKey", boss, off))
        assertEquals(true, switchRow(modelKey)?.get(KillSwitchRows.isOff))
        assertEquals(
            HttpStatusCode.UnprocessableEntity,
            client.post("/ai/switches/model:Evil<x>/y", boss, off).status,
        )
    }

    @Test
    fun spendLimits_hardBelowSoftIs422_emptyHardMeansNone() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        fun limits(soft: String, hard: String) = parameters {
            append("soft_limit_usd", soft)
            append("hard_limit_usd", hard)
            append("reason", "launch week")
        }
        val before = h.sql { SpendSettings.selectAll().single()[SpendSettings.softLimitMicros] }

        assertEquals(HttpStatusCode.UnprocessableEntity, client.post("/ai/spend", boss, limits("5", "4")).status)
        assertEquals(before, h.sql { SpendSettings.selectAll().single()[SpendSettings.softLimitMicros] })

        assertRedirected(client.post("/ai/spend", boss, limits("2.50", "")))
        val row = h.sql { SpendSettings.selectAll().single() }
        assertEquals(2_500_000L, row[SpendSettings.softLimitMicros])
        assertNull(row[SpendSettings.hardLimitMicros])
        assertContains(client.get("/ai/models") { session(boss) }.bodyAsText(), "chat never stops")

        assertRedirected(client.post("/ai/spend", boss, limits("2", "4"))) // back to the V011 seed (D2)
    }

    @Test
    fun priceRefresh_updatesOnlyKnownModels_andSkipsBadItems() {
        val known = model("known")
        val other = model("other")
        val body = """
            {"data":[
              {"id":"$known","pricing":{"prompt":"0.0000005","completion":"0.000003"}},
              {"id":"$known","pricing":{"prompt":"9","completion":"9"}},
              {"id":"$other","pricing":{"prompt":"-1","completion":"0.000003"}},
              {"id":"${model("new")}","pricing":{"prompt":"0.000001","completion":"0.000002"}},
              {"id":"evil/<script>","pricing":{"prompt":"0.1","completion":"0.1"}},
              {"id":"${model("exp")}","pricing":{"prompt":"1e-7","completion":"1e-7"}},
              {"id":42,"pricing":{"prompt":0.1}},
              "not an object"
            ]}
        """.trimIndent()
        h.app(withFeed(body)) { client ->
            val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
            client.addPrice(boss, known, input = "7.00")
            client.addPrice(boss, other, input = "7.00")

            val refresh = client.post("/ai/prices/refresh", boss)

            assertEquals("/ai/models?refreshed=1", refresh.headers[HttpHeaders.Location])
            val updated = assertNotNull(price(known))
            assertEquals(500_000L, updated[ModelPrices.inputMicrosPerMtok]) // 0.0000005 $/token = $0.50 / M
            assertEquals(3_000_000L, updated[ModelPrices.outputMicrosPerMtok])
            assertEquals("openrouter_sync", updated[ModelPrices.priceSource])
            assertEquals(7_000_000L, price(other)?.get(ModelPrices.inputMicrosPerMtok)) // "-1" skipped
            assertNull(price(model("new")), "refresh never adds models")
            assertNull(price("evil/<script>"))
            assertEquals(
                "ai.price.refresh",
                h.sql {
                    AuditLog.selectAll().orderBy(AuditLog.id).last()[AuditLog.action]
                },
            )
        }
    }

    @Test
    fun priceRefresh_refusesAHugeOrBrokenAnswer_andChangesNothing() {
        val known = model("big")
        val huge = """{"data":[{"id":"$known","pricing":{"prompt":"0.000001","completion":"0.000001"}}],"pad":"""" +
            "x".repeat(2 * 1024 * 1024) + "\"}"
        val boss = h.signedIn(AdminRole.SUPER_ADMIN, "boss")
        listOf(huge, "<html>not json</html>", """{"data":"nope"}""").forEach { body ->
            h.app(withFeed(body)) { client ->
                client.addPrice(boss, known, input = "7.00")

                val refresh = client.post("/ai/prices/refresh", boss)

                assertEquals(HttpStatusCode.UnprocessableEntity, refresh.status)
                assertContains(refresh.bodyAsText(), "Nothing changed")
                assertEquals(7_000_000L, price(known)?.get(ModelPrices.inputMicrosPerMtok))
            }
        }
    }

    @Test
    fun usage_masksUserIds_labelsResults_andCountsToday() = h.app { client ->
        // A UTC day nobody else uses, so "today" holds exactly these rows (set before signing in: sessions expire).
        h.clock.instant = Instant.parse("2031-01-01T12:00:00Z").plusSeconds(Random.nextLong(0, 3_000L) * 86_400)
        val admin = h.signedIn(AdminRole.ADMIN)
        val m = model("usage")
        insertCall(m, "abcdEFGH12345678", "chat", attempt = 1, status = "ok", latencyMs = 1_000, cached = 900)
        insertCall(m, "abcdEFGH12345678", "chat", attempt = 1, status = "error", code = "provider_5xx")
        insertCall(m, "abcdEFGH12345678", "chat", attempt = 2, status = "ok", latencyMs = 3_000)
        insertCall(m, null, "memory_upkeep", attempt = 1, status = "blocked", code = "spend_guard")
        insertCall(m, "zyxw98765432QRST", "chat", attempt = 1, status = "blocked", code = "over_max")

        val page = client.get("/ai/usage?model=$m") { session(admin) }.bodyAsText()

        assertContains(page, "Prompt and reply text are never stored here.")
        assertContains(page, "u_abcd…5678")
        assertFalse(page.contains("abcdEFGH12345678"), "the full user id never reaches the page")
        assertContains(page, "system")
        assertContains(page, "blocked · spend guard")
        assertContains(page, "refused · over max")
        assertContains(page, "error · provider_5xx")
        assertContains(page, ">fallback<")
        assertContains(page, "chat 4 · memory upkeep 1") // calls today, by task
        assertContains(page, "2.0 s / 2.9 s") // percentile_cont over 1000 ms and 3000 ms
        assertContains(page, "25.0 %") // 1 fallback per 4 first attempts
        assertContains(page, ">Cached<")
        assertContains(page, ">75 %<") // 900 of 1,200 input tokens came from the prompt cache
        assertContains(page, ">0 %<")

        val none = client.get("/ai/usage?model=${model("never-called")}") { session(admin) }.bodyAsText()
        assertContains(none, "No calls match")
    }

    @Test
    fun usage_pagesOlderRowsByKeyset() = h.app { client ->
        val admin = h.signedIn(AdminRole.ADMIN)
        val m = model("paging")
        repeat(AiUsageService.PAGE + 3) { insertCall(m, "pageUser000000", "chat", 1, "ok", latencyMs = it) }

        val first = client.get("/ai/usage?model=$m") { session(admin) }.bodyAsText()
        val older = Regex("href=\"(/ai/usage\\?[^\"]+)\"").find(first)?.groupValues?.get(1)?.replace("&amp;", "&")

        assertNotNull(older, "a full page offers Load older")
        val second = client.get(older) { session(admin) }.bodyAsText()
        assertEquals(3, Regex("u_page…0000").findAll(second).count())
        assertFalse(second.contains("Load older"))
    }

    // ---- helpers ----

    private fun withFeed(body: String): AdminContext {
        val engine =
            MockEngine { respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }
        val feed = OpenRouterPriceFeed("https://openrouter.test/api/v1/models") { HttpClient(engine) }
        return AdminContext(h.db, h.config, h.ctx.idTokens, priceFeed = feed)
    }

    /** ai_calls is written by the API (app_api); app_admin may only read it. Never UPDATE/DELETE/TRUNCATE it. */
    private fun insertCall(
        model: String,
        userId: String?,
        task: String,
        attempt: Int,
        status: String,
        code: String? = null,
        latencyMs: Int? = null,
        cached: Int = 0,
    ) = AdminTestDb.postgres.connectAs("app_api", TestPostgres.API_PASSWORD) { conn ->
        conn.prepareStatement(INSERT_CALL).use { st ->
            st.setObject(1, newId())
            st.setString(2, userId)
            st.setString(3, task)
            st.setString(4, model)
            st.setShort(5, attempt.toShort())
            st.setString(6, if (userId == null) "system" else "user")
            st.setString(7, status)
            st.setString(8, code)
            st.setObject(9, latencyMs, Types.INTEGER)
            st.setTimestamp(10, Timestamp.from(h.clock.instant))
            st.setInt(11, cached)
            st.executeUpdate()
        }
    }

    private companion object {
        const val INSERT_CALL = """
            INSERT INTO ai.ai_calls (id, user_id, task, model, attempt, billed_to, status, error_code, latency_ms,
                created_at, cached_input_tokens, input_tokens, output_tokens, cost_micros)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1200, 300, 2400)
        """
    }
}
