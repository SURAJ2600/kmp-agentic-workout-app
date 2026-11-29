// s-ai data: routes per task, model prices, kill switches and the spend guard (ai.* tables, V011). Any admin reads;
// writes are super-admin only (Application.kt) and each one is ONE adminAction: the change + its audit row together.
// Row locks (FOR UPDATE) + the route's updated_at check turn "two admins saved at once" into a 409, never a lost edit.
// No caches anywhere: the API reads these tables fresh on every AI call, so a change works on the very next call.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.ai.AiCalls
import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.KillSwitchRows
import app.yeahbuddy.server.ai.ModelPrices
import app.yeahbuddy.server.ai.ModelRoutes
import app.yeahbuddy.server.ai.SpendDays
import app.yeahbuddy.server.ai.SpendSettings
import app.yeahbuddy.server.ai.SwitchKeys
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

data class RouteView(
    val task: AiTask,
    val primary: String,
    val fallback: String?,
    val maxOutputTokens: Int,
    val maxCostMicros: Long,
    val enabled: Boolean,
    val updatedAt: OffsetDateTime,
)

data class PriceView(
    val model: String,
    val inputMicrosPerMtok: Long,
    val outputMicrosPerMtok: Long,
    val source: String,
    val updatedAt: OffsetDateTime,
)

data class SwitchView(val key: String, val off: Boolean, val reason: String?)

data class SpendView(val softMicros: Long, val hardMicros: Long?, val spentMicros: Long, val reservedMicros: Long)

/** Everything /ai/models shows. [callsToday] = ai_calls rows per task wire since 00:00 UTC. */
data class AiOverview(
    val routes: Map<AiTask, RouteView>,
    val prices: List<PriceView>,
    val switches: List<SwitchView>,
    val spend: SpendView,
    val callsToday: Map<String, Long>,
) {
    /** Models some route uses -> who uses them ("Chat", "Chat fallback"). */
    val usedBy: Map<String, List<String>> = routes.values
        .flatMap { r ->
            val task = pretty(r.task.wire)
            listOfNotNull(r.primary to task, r.fallback?.let { it to "$task fallback" })
        }
        .groupBy({ it.first }, { it.second })
}

class AiService(private val ctx: AdminContext) {

    suspend fun overview(): AiOverview = ctx.db.read {
        val today = LocalDate.ofInstant(ctx.db.clock.instant(), ZoneOffset.UTC)
        val routes = ModelRoutes.selectAll().map { it.toRoute() }.associateBy { it.task }
        val used = routes.values.flatMap { listOfNotNull(it.primary, it.fallback) }.toSet()
        AiOverview(
            routes = routes,
            prices = ModelPrices.selectAll().orderBy(ModelPrices.model to SortOrder.ASC).map { it.toPrice() },
            switches = switches(used),
            spend = spend(today),
            callsToday = callsPerTask(today),
        )
    }

    /** Creates or changes the route for [task]; 409 when someone saved it after the admin opened the page. */
    suspend fun saveRoute(actor: Actor, task: AiTask, form: RouteForm) =
        ctx.db.adminAction(actor, "ai.route.update", "model_route", task.wire) { entry ->
            val current = ModelRoutes.selectAll().where { ModelRoutes.task eq task.wire }.forUpdate().singleOrNull()
                ?.toRoute()
            checkFresh(current?.updatedAt, form.expectedUpdatedAt)
            requirePriced(listOfNotNull(form.primary, form.fallback))
            if (current == null) insertRoute(actor, task, form) else updateRoute(actor, current, form)
            entry.before = current?.toJson()
            entry.after = routeJson(form.primary, form.fallback, form.maxOutputTokens, form.maxCostMicros, form.enabled)
            entry.reason = form.reason
        }

    /** Adds a model price or changes one (source becomes `manual`). */
    suspend fun savePrice(actor: Actor, form: PriceForm) =
        ctx.db.adminAction(actor, "ai.price.upsert", "model_price", form.model) { entry ->
            val current = lockPrice(form.model)
            if (current == null) {
                val now = ctx.db.now()
                val added = ModelPrices.insertIgnore {
                    it[model] = form.model
                    it[inputMicrosPerMtok] = form.inputMicrosPerMtok
                    it[outputMicrosPerMtok] = form.outputMicrosPerMtok
                    it[imageMicros] = 0
                    it[priceSource] = MANUAL
                    it[createdAt] = now
                    it[updatedAt] = now
                }.insertedCount
                if (added == 0) throw EditRejected(true, listOf(SAVED_MEANWHILE))
            } else {
                setPrice(form.model, form.inputMicrosPerMtok, form.outputMicrosPerMtok, MANUAL, current.updatedAt)
            }
            entry.before = current?.toJson()
            entry.after = priceJson(form.inputMicrosPerMtok, form.outputMicrosPerMtok, MANUAL)
        }

    /** Removes a price nobody uses; a route still pointing at it is a 409 (the FK would refuse it anyway). */
    suspend fun deletePrice(actor: Actor, model: String) =
        ctx.db.adminAction(actor, "ai.price.delete", "model_price", model) { entry ->
            val current = lockPrice(model) ?: throw EditRejected(true, listOf("That price is already gone."))
            val users = ModelRoutes.select(ModelRoutes.task)
                .where { (ModelRoutes.primaryModel eq model) or (ModelRoutes.fallbackModel eq model) }
                .map { pretty(it[ModelRoutes.task]) }
            if (users.isNotEmpty()) {
                throw EditRejected(true, listOf("$model is used by: ${users.joinToString()}. Change the route first."))
            }
            ModelPrices.deleteWhere { ModelPrices.model eq model }
            entry.before = current.toJson()
        }

    /** Fetches OpenRouter's prices (no DB transaction open during the HTTP call), then [refreshPrices]. */
    suspend fun refreshFromFeed(actor: Actor): Int {
        val quotes = try {
            ctx.priceFeed.fetch()
        } catch (e: PriceFeedUnavailable) {
            val message = "OpenRouter's price list couldn't be read (${e.message}). Nothing changed."
            throw EditRejected(false, listOf(message))
        }
        return refreshPrices(actor, quotes)
    }

    /**
     * Applies [quotes] (fetched BEFORE this call: never hold a transaction during HTTP) to the models already in the
     * table; new models are never added this way. Returns how many prices were updated.
     */
    suspend fun refreshPrices(actor: Actor, quotes: Map<String, PriceQuote>): Int =
        ctx.db.adminAction(actor, "ai.price.refresh", "model_price") { entry ->
            val known = ModelPrices.selectAll().forUpdate().map { it.toPrice() }.filter { it.model in quotes }
            known.forEach { price ->
                val quote = quotes.getValue(price.model)
                setPrice(price.model, quote.inputMicrosPerMtok, quote.outputMicrosPerMtok, SYNCED, price.updatedAt)
            }
            entry.after = buildJsonObject { put("updated", known.size) }
            known.size
        }

    /** Sets switch [SwitchForm.key] to the wanted state (not a toggle: a double click can't flip it back). */
    suspend fun setSwitch(actor: Actor, form: SwitchForm) =
        ctx.db.adminAction(actor, "ai.kill_switch.set", "kill_switch", form.key) { entry ->
            val current = KillSwitchRows.selectAll().where { KillSwitchRows.key eq form.key }.forUpdate()
                .singleOrNull()
            val now = current?.let { ctx.db.nextStamp(it[KillSwitchRows.updatedAt]) } ?: ctx.db.now()
            if (current == null) {
                insertSwitch(actor, form, now)
            } else {
                KillSwitchRows.update({ KillSwitchRows.key eq form.key }) {
                    it[isOff] = form.off
                    it[reason] = form.reason
                    it[updatedBy] = actor.adminId
                    it[updatedAt] = now
                }
            }
            entry.before = current?.let { buildJsonObject { put("is_off", it[KillSwitchRows.isOff]) } }
            entry.after = buildJsonObject { put("is_off", form.off) }
            entry.reason = form.reason
        }

    suspend fun setSpend(actor: Actor, form: SpendForm) =
        ctx.db.adminAction(actor, "ai.spend_limit.update", "spend_settings") { entry ->
            val current = SpendSettings.selectAll().forUpdate().single()
            SpendSettings.update({ SpendSettings.id eq true }) {
                it[softLimitMicros] = form.softMicros
                it[hardLimitMicros] = form.hardMicros
                it[updatedBy] = actor.adminId
                it[updatedAt] = ctx.db.nextStamp(current[SpendSettings.updatedAt])
            }
            entry.before = limitsJson(current[SpendSettings.softLimitMicros], current[SpendSettings.hardLimitMicros])
            entry.after = limitsJson(form.softMicros, form.hardMicros)
            entry.reason = form.reason
        }

    // ---- reads ----

    /** The seven fixed switches, then one per model a route uses or that has a row already (so it can be undone). */
    private fun switches(used: Set<String>): List<SwitchView> {
        val rows = KillSwitchRows.selectAll().associate {
            val key = it[KillSwitchRows.key]
            key to SwitchView(key, it[KillSwitchRows.isOff], it[KillSwitchRows.reason])
        }
        val modelKeys = (used.map(SwitchKeys::model) + rows.keys.filter { it.startsWith(SwitchKeys.MODEL_PREFIX) })
            .distinct().sorted()
        return (SwitchRows.fixed + modelKeys).map { rows[it] ?: SwitchView(it, off = false, reason = null) }
    }

    private fun spend(today: LocalDate): SpendView {
        val limits = SpendSettings.selectAll().single()
        val day = SpendDays.selectAll().where { SpendDays.day eq today }.singleOrNull()
        return SpendView(
            softMicros = limits[SpendSettings.softLimitMicros],
            hardMicros = limits[SpendSettings.hardLimitMicros],
            spentMicros = day?.get(SpendDays.spentMicros) ?: 0,
            reservedMicros = day?.get(SpendDays.reservedMicros) ?: 0,
        )
    }

    private fun callsPerTask(today: LocalDate): Map<String, Long> {
        val start = today.atStartOfDay().atOffset(ZoneOffset.UTC)
        val calls = AiCalls.id.count()
        return AiCalls.select(AiCalls.task, calls)
            .where { (AiCalls.createdAt greaterEq start) and (AiCalls.createdAt less start.plusDays(1)) }
            .groupBy(AiCalls.task)
            .associate { it[AiCalls.task] to it[calls] }
    }

    // ---- writes ----

    private fun insertRoute(actor: Actor, task: AiTask, form: RouteForm) {
        val now = ctx.db.now()
        val added = ModelRoutes.insertIgnore {
            it[ModelRoutes.task] = task.wire
            it[createdAt] = now
            writeRoute(it, form, actor, now)
        }.insertedCount
        if (added == 0) throw EditRejected(true, listOf(SAVED_MEANWHILE))
    }

    private fun updateRoute(actor: Actor, current: RouteView, form: RouteForm) {
        ModelRoutes.update({ ModelRoutes.task eq current.task.wire }) {
            writeRoute(it, form, actor, ctx.db.nextStamp(current.updatedAt))
        }
    }

    private fun writeRoute(row: UpdateBuilder<*>, form: RouteForm, actor: Actor, now: OffsetDateTime) {
        row[ModelRoutes.primaryModel] = form.primary
        row[ModelRoutes.fallbackModel] = form.fallback
        row[ModelRoutes.maxOutputTokens] = form.maxOutputTokens
        row[ModelRoutes.maxCostMicros] = form.maxCostMicros
        row[ModelRoutes.enabled] = form.enabled
        row[ModelRoutes.updatedBy] = actor.adminId
        row[ModelRoutes.updatedAt] = now
    }

    private fun insertSwitch(actor: Actor, form: SwitchForm, now: OffsetDateTime) {
        val added = KillSwitchRows.insertIgnore {
            it[key] = form.key
            it[isOff] = form.off
            it[reason] = form.reason
            it[updatedBy] = actor.adminId
            it[createdAt] = now
            it[updatedAt] = now
        }.insertedCount
        if (added == 0) throw EditRejected(true, listOf(SAVED_MEANWHILE))
    }

    private fun setPrice(model: String, input: Long, output: Long, source: String, previous: OffsetDateTime) {
        ModelPrices.update({ ModelPrices.model eq model }) {
            it[inputMicrosPerMtok] = input
            it[outputMicrosPerMtok] = output
            it[priceSource] = source
            it[updatedAt] = ctx.db.nextStamp(previous)
        }
    }

    private fun lockPrice(model: String): PriceView? =
        ModelPrices.selectAll().where { ModelPrices.model eq model }.forUpdate().singleOrNull()?.toPrice()

    /** Locks the models' price rows (a delete of one must wait for this save) and refuses unknown ones. */
    private fun requirePriced(models: List<String>) {
        val known = ModelPrices.select(ModelPrices.model).where { ModelPrices.model inList models }.forUpdate()
            .map { it[ModelPrices.model] }.toSet()
        val missing = models.filter { it !in known }
        if (missing.isNotEmpty()) {
            throw EditRejected(false, missing.map { "Add a price for $it first (Model prices below)." })
        }
    }

    private fun checkFresh(actual: OffsetDateTime?, expected: OffsetDateTime?) {
        val same = if (actual == null) expected == null else expected?.toInstant() == actual.toInstant()
        if (!same) throw EditRejected(true, listOf("Someone changed this route after you opened the page. Reload."))
    }

    private companion object {
        const val MANUAL = "manual"
        const val SYNCED = "openrouter_sync"
        const val SAVED_MEANWHILE = "Someone else saved this at the same moment. Reload and try again."

        fun ResultRow.toRoute() = RouteView(
            task = AiTask.entries.first { it.wire == this[ModelRoutes.task] },
            primary = this[ModelRoutes.primaryModel],
            fallback = this[ModelRoutes.fallbackModel],
            maxOutputTokens = this[ModelRoutes.maxOutputTokens],
            maxCostMicros = this[ModelRoutes.maxCostMicros],
            enabled = this[ModelRoutes.enabled],
            updatedAt = this[ModelRoutes.updatedAt],
        )

        fun ResultRow.toPrice() = PriceView(
            model = this[ModelPrices.model],
            inputMicrosPerMtok = this[ModelPrices.inputMicrosPerMtok],
            outputMicrosPerMtok = this[ModelPrices.outputMicrosPerMtok],
            source = this[ModelPrices.priceSource],
            updatedAt = this[ModelPrices.updatedAt],
        )

        fun RouteView.toJson() = routeJson(primary, fallback, maxOutputTokens, maxCostMicros, enabled)

        fun PriceView.toJson() = priceJson(inputMicrosPerMtok, outputMicrosPerMtok, source)

        fun routeJson(primary: String, fallback: String?, tokens: Int, costMicros: Long, enabled: Boolean) =
            buildJsonObject {
                put("primary_model", primary)
                put("fallback_model", fallback)
                put("max_output_tokens", tokens)
                put("max_cost_micros", costMicros)
                put("enabled", enabled)
            }

        fun priceJson(input: Long, output: Long, source: String): JsonObject = buildJsonObject {
            put("input_micros_per_mtok", input)
            put("output_micros_per_mtok", output)
            put("source", source)
        }

        fun limitsJson(soft: Long, hard: Long?) = buildJsonObject {
            put("soft_limit_micros", soft)
            put("hard_limit_micros", hard)
        }
    }
}
