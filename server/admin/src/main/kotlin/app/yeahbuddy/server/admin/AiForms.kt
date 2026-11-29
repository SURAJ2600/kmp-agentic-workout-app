// The AI pages' form input, checked before anything touches the database. Money typed as dollars ("0.01") becomes
// micro-dollars through BigDecimal (never Double: 0.1 + 0.2 != 0.3 in floating point); anything that isn't a plain
// decimal with at most 6 places, or is out of range, is a 422 with a message. Model ids and switch keys follow the
// same patterns as the CHECK constraints in V011__ai_gateway.sql, so a bad value is refused here with a clear message.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.SwitchKeys
import io.ktor.http.Parameters
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.OffsetDateTime

/** OpenRouter model ids ("vendor/model"), as ai.model_prices.model allows them. */
object ModelIds {
    private const val MAX_LENGTH = 200
    private val PATTERN = Regex("^[a-z0-9~][a-z0-9._~-]*/[A-Za-z0-9._:~-]+$")

    fun isValid(id: String): Boolean = id.length <= MAX_LENGTH && PATTERN.matches(id)
}

/** Kill switch keys beyond the key grammar ([SwitchKeys]): the fixed rows and what the form accepts. */
object SwitchRows {
    /** The seven rows V011 seeds, in the order the page lists them. */
    val fixed: List<String> = listOf(SwitchKeys.ALL, SwitchKeys.COMPANION) + AiTask.entries.map(SwitchKeys::task)

    fun isValid(key: String): Boolean = key in fixed ||
        (key.startsWith(SwitchKeys.MODEL_PREFIX) && ModelIds.isValid(key.removePrefix(SwitchKeys.MODEL_PREFIX)))
}

/** Dollars <-> micro-dollars (1 USD = 1_000_000 micros). */
object Usd {
    private const val MICROS_SCALE = 6
    private val PLAIN = Regex("^\\d{1,9}(\\.\\d{1,6})?$")

    /** "0.01" or "$0.01" -> 10_000; null when it isn't a plain amount or is outside [min]..[max] micros. */
    fun toMicros(text: String?, min: Long, max: Long): Long? = text?.trim()?.removePrefix("$")
        ?.takeIf(PLAIN::matches)
        ?.toBigDecimal()
        ?.movePointRight(MICROS_SCALE)
        ?.longValueExact()
        ?.takeIf { it in min..max }

    /** 10_000 -> "$0.010" with [places] decimals (half up). */
    fun format(micros: Long, places: Int): String = "$" + plain(micros, places)

    /** 500_000 -> "0.50": at least [minPlaces] decimals, more when the amount needs them. */
    fun plain(micros: Long, minPlaces: Int): String {
        val usd = BigDecimal.valueOf(micros, MICROS_SCALE).stripTrailingZeros()
        return usd.setScale(maxOf(minPlaces, usd.scale()), RoundingMode.HALF_UP).toPlainString()
    }
}

/** Limits from V011's CHECKs (and sane caps for what the DB leaves open). */
object AiLimits {
    const val MAX_OUTPUT_TOKENS = 32_000
    const val MAX_COST_MICROS = 1_000_000L // $1 per call
    const val MAX_PRICE_MICROS = 10_000_000_000L // $10,000 per million tokens: only a typo goes higher
    const val MAX_DAILY_LIMIT_MICROS = 10_000_000_000L // $10,000 a day
    const val MAX_REASON = 300
}

/** POST /ai/routes/{task}. [expectedUpdatedAt] null = the admin saw no route yet. */
data class RouteForm(
    val primary: String,
    val fallback: String?,
    val maxOutputTokens: Int,
    val maxCostMicros: Long,
    val enabled: Boolean,
    val expectedUpdatedAt: OffsetDateTime?,
    val reason: String?,
)

data class PriceForm(val model: String, val inputMicrosPerMtok: Long, val outputMicrosPerMtok: Long)

data class SwitchForm(val key: String, val off: Boolean, val reason: String?)

data class SpendForm(val softMicros: Long, val hardMicros: Long?, val reason: String?)

/** Collects every problem in a form, so the admin sees them all at once (422). */
internal class Problems {
    val messages = mutableListOf<String>()

    fun <T> need(value: T?, message: String): T? = value.also { if (it == null) messages += message }

    fun check(ok: Boolean, message: String) {
        if (!ok) messages += message
    }

    fun <T> result(build: () -> T): T = if (messages.isEmpty()) build() else throw EditRejected(false, messages)
}

object AiForms {

    fun route(form: Parameters): RouteForm {
        val p = Problems()
        val primary = p.need(form["primary_model"]?.trim()?.takeIf(ModelIds::isValid), "Pick a primary model.")
        val fallbackText = form["fallback_model"]?.trim().orEmpty()
        val fallback = fallbackText.ifEmpty { null }
        p.check(fallback == null || ModelIds.isValid(fallback), "Pick a fallback model or None.")
        p.check(fallback == null || fallback != primary, "The fallback must be a different model.")
        val tokens = p.need(
            form["max_output_tokens"]?.trim()?.toIntOrNull()?.takeIf { it in 1..AiLimits.MAX_OUTPUT_TOKENS },
            "Max output tokens: a whole number from 1 to 32000.",
        )
        val cost = p.need(
            Usd.toMicros(form["max_cost_usd"], 1, AiLimits.MAX_COST_MICROS),
            "Max cost per call: from $0.000001 to $1.00.",
        )
        val reason = reason(form, p)
        return p.result {
            RouteForm(primary!!, fallback, tokens!!, cost!!, form["enabled"] != null, stamp(form), reason)
        }
    }

    fun price(form: Parameters): PriceForm {
        val p = Problems()
        val model = p.need(
            form["model"]?.trim()?.takeIf(ModelIds::isValid),
            "Model id like vendor/model-name (lower-case vendor, no spaces or < >).",
        )
        val input = p.need(perMtok(form["input_usd"]), "Input price: dollars per million tokens, e.g. 0.50.")
        val output = p.need(perMtok(form["output_usd"]), "Output price: dollars per million tokens, e.g. 3.00.")
        return p.result { PriceForm(model!!, input!!, output!!) }
    }

    fun switch(key: String, form: Parameters): SwitchForm {
        val p = Problems()
        p.check(SwitchRows.isValid(key), "Unknown switch.")
        val off = p.need(form["off"]?.toBooleanStrictOrNull(), "Say whether to turn it off or on.")
        val reason = reason(form, p)
        p.check(off != true || reason != null, "Give a reason for turning it off (1–300 characters).")
        return p.result { SwitchForm(key, off!!, reason) }
    }

    fun spend(form: Parameters): SpendForm {
        val p = Problems()
        val soft = p.need(
            Usd.toMicros(form["soft_limit_usd"], 1, AiLimits.MAX_DAILY_LIMIT_MICROS),
            "Soft limit: dollars per day, more than 0.",
        )
        val hardText = form["hard_limit_usd"]?.trim().orEmpty()
        val hard = hardText.ifEmpty { null }?.let { Usd.toMicros(it, 1, AiLimits.MAX_DAILY_LIMIT_MICROS) }
        p.check(hardText.isEmpty() || hard != null, "Hard limit: dollars per day, or empty for none.")
        p.check(soft == null || hard == null || hard >= soft, "The hard limit can't be below the soft limit.")
        val reason = reason(form, p)
        return p.result { SpendForm(soft!!, hard, reason) }
    }

    private fun perMtok(text: String?): Long? = Usd.toMicros(text, 0, AiLimits.MAX_PRICE_MICROS)

    internal fun reason(form: Parameters, p: Problems): String? {
        val reason = form["reason"]?.trim()?.ifEmpty { null }
        p.check(reason == null || reason.length <= AiLimits.MAX_REASON, "Keep the reason under 300 characters.")
        return reason?.take(AiLimits.MAX_REASON)
    }

    internal fun stamp(form: Parameters): OffsetDateTime? =
        form["updated_at"]?.trim()?.ifEmpty { null }?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
}
