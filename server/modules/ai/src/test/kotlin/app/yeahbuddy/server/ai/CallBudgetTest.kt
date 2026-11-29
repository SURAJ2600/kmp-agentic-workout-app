// The size check before a call: how many output tokens fit the per-call maximum, fee included.
package app.yeahbuddy.server.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CallBudgetTest {

    // $1 per million input tokens, $2 per million output tokens.
    private val price = ModelPrice("test/model", inputMicrosPerMtok = 1_000_000, outputMicrosPerMtok = 2_000_000, 0)

    private fun budget(maxCost: Long, cap: Int = 1_000, input: Int = 10, feeBps: Int = 0) =
        CallBudget(inputTokens = input, outputCap = cap, maxCostMicros = maxCost, feeBasisPoints = feeBps)

    @Test
    fun `picks the most output tokens that fit exactly`() {
        // 10 in = 10 micros; each output token 2 micros: 10 + 2 × 45 = 100.
        assertEquals(45, budget(maxCost = 100).maxOutputTokens(price))
        assertEquals(44, budget(maxCost = 99).maxOutputTokens(price))
    }

    @Test
    fun `never goes above the output cap`() {
        assertEquals(30, budget(maxCost = 1_000_000, cap = 30).maxOutputTokens(price))
    }

    @Test
    fun `zero when not even one output token fits`() {
        assertEquals(0, budget(maxCost = 11).maxOutputTokens(price))
        assertEquals(1, budget(maxCost = 12).maxOutputTokens(price))
    }

    @Test
    fun `counts the fee`() {
        // 10 + 2 × 45 = 100 → with 5.5 % = 106 (rounded up).
        assertEquals(106, budget(maxCost = 1_000, feeBps = 550).costMicros(price, 10, 45))
        assertEquals(45, budget(maxCost = 106, feeBps = 550).maxOutputTokens(price))
    }

    @Test
    fun `the reservation is the worst case, capped at the max cost, and an access cap only lowers it`() {
        assertEquals(100, budget(maxCost = 500).reserveMicros(price, 45))
        assertEquals(80, budget(maxCost = 80).reserveMicros(price, 45))
        assertEquals(50, budget(maxCost = 80).cappedAt(50).maxCostMicros)
        assertEquals(80, budget(maxCost = 80).cappedAt(500).maxCostMicros)
        assertEquals(80, budget(maxCost = 80).cappedAt(null).maxCostMicros)
    }

    @Test
    fun `the request may ask for fewer output tokens than the route allows, never more`() {
        val route = AiRoute(AiTask.CHAT, price, null, maxOutputTokens = 300, maxCostMicros = 10_000, enabled = true)
        val hello = listOf(AiMessage.User("123456"))

        assertEquals(2 + 4, CallBudget.of(AiRequest(hello), route, 550).inputTokens)
        assertEquals(300, CallBudget.of(AiRequest(hello), route, 550).outputCap)
        assertEquals(50, CallBudget.of(AiRequest(hello, maxOutputTokens = 50), route, 550).outputCap)
        assertEquals(300, CallBudget.of(AiRequest(hello, maxOutputTokens = 5_000), route, 550).outputCap)
    }

    // ---- input estimate: an upper bound, also for non-Latin scripts ----

    private val route = AiRoute(AiTask.CHAT, price, null, maxOutputTokens = 300, maxCostMicros = 10_000, enabled = true)

    private fun inputOf(vararg messages: AiMessage) = CallBudget.of(AiRequest(messages.toList()), route, 0).inputTokens

    @Test
    fun `a 300-character Devanagari prompt counts at least 300 input tokens`() {
        val hindi = "नमस्ते".repeat(50) // 6 code points each; chars / 3 would have guessed 100 tokens
        assertEquals(300, hindi.length)

        assertTrue(inputOf(AiMessage.User(hindi)) >= 300, "got ${inputOf(AiMessage.User(hindi))}")
    }

    @Test
    fun `an ASCII prompt is still about chars over three, plus the message overhead`() {
        assertEquals(100 + 4, inputOf(AiMessage.User("a".repeat(300))))
    }

    @Test
    fun `every message adds its overhead`() {
        assertEquals(1 + 4, inputOf(AiMessage.User("hi")))
        assertEquals(2 + 3 * 4, inputOf(AiMessage.System("hi"), AiMessage.User("hi"), AiMessage.Assistant("hi")))
    }
}
