// Money maths for AI calls, in micro-dollars (1 USD = 1_000_000 micros) held in Long, never Double. Every rounding
// goes UP: the spend guard must never under-count. Prices are micros per million tokens (ai.model_prices).
package app.yeahbuddy.server.ai

import java.math.BigDecimal
import java.math.RoundingMode

object CostMath {
    private const val TOKENS_PER_PRICE_UNIT = 1_000_000L
    private const val BASIS_POINTS_WHOLE = 10_000L
    private const val USD_TO_MICROS_SHIFT = 6
    private const val CHARS_PER_TOKEN = 3L // ASCII chars per token, rounded down: generous
    private const val ASCII_END = 0x80
    private const val MESSAGE_OVERHEAD_TOKENS = 4

    /** Priced cost of a call: ceil((in × inPrice + out × outPrice) / 1M). */
    fun estimateMicros(
        inputTokens: Int,
        outputTokens: Int,
        inputMicrosPerMtok: Long,
        outputMicrosPerMtok: Long,
    ): Long {
        require(inputTokens >= 0 && outputTokens >= 0 && inputMicrosPerMtok >= 0 && outputMicrosPerMtok >= 0)
        val total = Math.addExact(
            Math.multiplyExact(inputTokens.toLong(), inputMicrosPerMtok),
            Math.multiplyExact(outputTokens.toLong(), outputMicrosPerMtok),
        )
        return Math.ceilDiv(total, TOKENS_PER_PRICE_UNIT)
    }

    /** Adds the OpenRouter fee: ceil(micros × (10_000 + bps) / 10_000); 550 bps = 5.5 %. */
    fun withFee(micros: Long, feeBasisPoints: Int): Long {
        require(micros >= 0 && feeBasisPoints >= 0)
        return Math.ceilDiv(Math.multiplyExact(micros, BASIS_POINTS_WHOLE + feeBasisPoints), BASIS_POINTS_WHOLE)
    }

    /** A provider-reported USD amount (e.g. `usage.cost` 0.0000123) as micros, rounded up. */
    fun usdToMicros(usd: BigDecimal): Long {
        require(usd.signum() >= 0)
        return usd.movePointRight(USD_TO_MICROS_SHIFT).setScale(0, RoundingMode.CEILING).longValueExact()
    }

    /**
     * Rough input tokens before the call (no tokenizer), an upper bound on purpose: [tokenEstimate] of every text the
     * request carries, plus a few tokens per message for the role and separators the provider adds.
     */
    fun inputTokenEstimate(texts: Iterable<CharSequence>, messageCount: Int): Int {
        require(messageCount >= 0)
        return Math.addExact(tokenEstimate(texts), Math.multiplyExact(MESSAGE_OVERHEAD_TOKENS, messageCount))
    }

    /**
     * Rough tokens of [texts]: ceil(ASCII chars / 3) + 1 per other code point. Latin text is ~4 chars per token, but
     * Devanagari, CJK or emoji are about one token per character (or more), so chars / 3 alone would under-count.
     */
    fun tokenEstimate(texts: Iterable<CharSequence>): Int {
        var ascii = 0L
        var other = 0L
        for (text in texts) {
            val asciiHere = text.count { it.code < ASCII_END }
            ascii += asciiHere
            other += Character.codePointCount(text, 0, text.length) - asciiHere
        }
        return Math.toIntExact(Math.ceilDiv(ascii, CHARS_PER_TOKEN) + other)
    }
}
