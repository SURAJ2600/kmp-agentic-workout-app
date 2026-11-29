// "Refresh prices from OpenRouter" (/ai/models): reads OpenRouter's PUBLIC model list (no API key) and returns each
// model's price in micro-dollars per million tokens. The list is outside data, so it is read defensively: at most
// 2 MB, 10 s, and every item is checked (model id pattern, plain non-negative decimal prices); a bad item is skipped,
// never trusted. The caller (AiService.refreshPrices) then updates ONLY models already in ai.model_prices.
package app.yeahbuddy.server.admin

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.math.RoundingMode

/** A model's list price: micro-dollars per million input / output tokens. */
data class PriceQuote(val inputMicrosPerMtok: Long, val outputMicrosPerMtok: Long)

/** The price list could not be fetched or read at all (individual bad items are skipped instead). */
class PriceFeedUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Where current model prices come from. Tests use one backed by Ktor's MockEngine. */
fun interface PriceFeed {
    /** Model id -> price, for every valid item in the list. */
    suspend fun fetch(): Map<String, PriceQuote>
}

class OpenRouterPriceFeed(private val url: String, clientFactory: () -> HttpClient = ::defaultClient) : PriceFeed {
    private val client by lazy(clientFactory) // made on the first refresh, not at start-up

    override suspend fun fetch(): Map<String, PriceQuote> = OpenRouterPrices.parse(download())

    private suspend fun download(): String = try {
        withTimeout(TIMEOUT_MS) {
            client.prepareGet(url).execute { response ->
                if (!response.status.isSuccess()) throw PriceFeedUnavailable("HTTP ${response.status.value}")
                // Read one byte past the cap: more than MAX_BYTES means the whole answer is refused.
                val bytes = response.bodyAsChannel().readRemaining(MAX_BYTES + 1).readByteArray()
                if (bytes.size > MAX_BYTES) throw PriceFeedUnavailable("the answer is over 2 MB")
                bytes.decodeToString()
            }
        }
    } catch (e: TimeoutCancellationException) {
        throw PriceFeedUnavailable("no answer within 10 s", e)
    } catch (e: IOException) {
        throw PriceFeedUnavailable("couldn't reach it", e)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val MAX_BYTES = 2L * 1024 * 1024

        fun defaultClient() = HttpClient(CIO) {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = TIMEOUT_MS
                requestTimeoutMillis = TIMEOUT_MS
            }
        }
    }
}

/** Strict reader for `{"data":[{"id":"vendor/model","pricing":{"prompt":"0.0000005","completion":"..."}}]}`. */
internal object OpenRouterPrices {
    private val json = Json { ignoreUnknownKeys = true }

    // USD per token as a plain decimal: no sign, no exponent ("-1" = variable pricing, skipped).
    private val PLAIN_DECIMAL = Regex("^\\d{1,6}(\\.\\d{1,24})?$")
    private const val USD_PER_TOKEN_TO_MICROS_PER_MTOK = 12 // × 1e6 tokens × 1e6 micros

    fun parse(body: String): Map<String, PriceQuote> {
        val root = try {
            json.parseToJsonElement(body)
        } catch (e: SerializationException) {
            throw PriceFeedUnavailable("the answer isn't JSON", e)
        }
        val items = (root as? JsonObject)?.get("data") as? JsonArray
            ?: throw PriceFeedUnavailable("the answer has no model list")
        // A repeated id keeps its first price.
        return items.mapNotNull(::quote).distinctBy { it.first }.toMap()
    }

    private fun quote(item: JsonElement): Pair<String, PriceQuote>? {
        val obj = item as? JsonObject
        val id = obj?.string("id")?.takeIf(ModelIds::isValid)
        val pricing = obj?.get("pricing") as? JsonObject
        val input = pricing?.string("prompt")?.let(::microsPerMtok)
        val output = pricing?.string("completion")?.let(::microsPerMtok)
        return if (id != null && input != null && output != null) id to PriceQuote(input, output) else null
    }

    /** "0.0000005" USD per token -> 500_000 micros per million tokens (rounded up: costs are never under-counted). */
    private fun microsPerMtok(usdPerToken: String): Long? = usdPerToken.takeIf(PLAIN_DECIMAL::matches)
        ?.toBigDecimal()
        ?.movePointRight(USD_PER_TOKEN_TO_MICROS_PER_MTOK)
        ?.setScale(0, RoundingMode.CEILING)
        ?.takeIf { it <= AiLimits.MAX_PRICE_MICROS.toBigDecimal() }
        ?.longValueExact()

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
}
