// CostMath: micro-dollar maths in Long, every rounding UP (the spend guard must never under-count).
package app.yeahbuddy.server.ai

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CostMathTest {

    @Test
    fun `estimate prices input and output tokens per million and rounds up`() {
        // 1000 in × $0.30/M + 500 out × $2.50/M = 300 + 1250 micros
        assertEquals(1_550, CostMath.estimateMicros(1_000, 500, 300_000, 2_500_000))
        // 1 token × 1 micro/M = 0.000001 micros → rounds up to 1
        assertEquals(1, CostMath.estimateMicros(1, 0, 1, 0))
        assertEquals(0, CostMath.estimateMicros(0, 0, 300_000, 2_500_000))
    }

    @Test
    fun `fee adds basis points and rounds up`() {
        assertEquals(1_055, CostMath.withFee(1_000, 550))
        assertEquals(2, CostMath.withFee(1, 550)) // 1.055 → 2
        assertEquals(1_000, CostMath.withFee(1_000, 0))
        assertEquals(0, CostMath.withFee(0, 550))
    }

    @Test
    fun `usd to micros keeps every digit and rounds up`() {
        assertEquals(13, CostMath.usdToMicros(BigDecimal("0.0000123")))
        assertEquals(15, CostMath.usdToMicros(BigDecimal("1.5E-5")))
        assertEquals(1, CostMath.usdToMicros(BigDecimal("0.0000001")))
        assertEquals(4_000_000, CostMath.usdToMicros(BigDecimal("4")))
        assertEquals(0, CostMath.usdToMicros(BigDecimal.ZERO))
    }

    @Test
    fun `token estimate is ASCII chars over three, rounded up, plus one per other code point`() {
        assertEquals(0, CostMath.tokenEstimate(emptyList()))
        assertEquals(1, CostMath.tokenEstimate(listOf("a")))
        assertEquals(1, CostMath.tokenEstimate(listOf("abc")))
        assertEquals(2, CostMath.tokenEstimate(listOf("ab", "cd")), "counted over all texts, then rounded")
        assertEquals(3, CostMath.tokenEstimate(listOf("नमस")), "Devanagari: one per character")
        assertEquals(2, CostMath.tokenEstimate(listOf("\uD83D\uDCAA!")), "an emoji is one code point, not two chars")
    }

    @Test
    fun `input token estimate adds four per message`() {
        assertEquals(8, CostMath.inputTokenEstimate(emptyList(), messageCount = 2))
        assertEquals(6, CostMath.inputTokenEstimate(listOf("123456"), messageCount = 1))
    }

    @Test
    fun `negative inputs and overflow are refused`() {
        assertFailsWith<IllegalArgumentException> { CostMath.usdToMicros(BigDecimal("-0.01")) }
        assertFailsWith<IllegalArgumentException> { CostMath.withFee(-1, 550) }
        assertFailsWith<IllegalArgumentException> { CostMath.estimateMicros(-1, 0, 1, 1) }
        assertFailsWith<IllegalArgumentException> { CostMath.inputTokenEstimate(emptyList(), -1) }
        assertFailsWith<ArithmeticException> { CostMath.withFee(Long.MAX_VALUE, 550) }
    }
}
