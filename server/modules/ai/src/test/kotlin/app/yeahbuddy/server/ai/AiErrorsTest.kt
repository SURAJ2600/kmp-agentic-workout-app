// What each gateway failure becomes for the apps (OpenAPI: 503 companion_paused + Retry-After, 402 with resetsAt,
// 503 model_unavailable). Messages are fixed text, never anything from a provider.
package app.yeahbuddy.server.ai

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AiErrorsTest {

    @Test
    fun `a blocked call is 503 companion_paused with Retry-After 60`() {
        val api = AiBlocked("spend_guard").toApiException()

        assertEquals(HttpStatusCode.ServiceUnavailable, api.status)
        assertEquals("companion_paused", api.code)
        assertEquals("The companion is taking a short break", api.message)
        assertEquals(mapOf("Retry-After" to "60"), api.headers)
    }

    @Test
    fun `out of credits is 402 with resetsAt in details`() {
        val resetsAt = Instant.parse("2026-11-26T00:00:00Z")
        val api = AiAccessDenied(DenyReason.CREDITS_EXHAUSTED, resetsAt).toApiException()

        assertEquals(HttpStatusCode.PaymentRequired, api.status)
        assertEquals("credits_exhausted", api.code)
        assertEquals(buildJsonObject { put("resetsAt", JsonPrimitive("2026-11-26T00:00:00Z")) }, api.details)
    }

    @Test
    fun `no subscription is 402 subscription_required without details`() {
        val api = AiAccessDenied(DenyReason.SUBSCRIPTION_REQUIRED, null).toApiException()

        assertEquals(HttpStatusCode.PaymentRequired, api.status)
        assertEquals("subscription_required", api.code)
        assertNull(api.details)
    }

    @Test
    fun `both models failed is 503 model_unavailable without Retry-After`() {
        val api = AiModelUnavailable().toApiException()

        assertEquals(HttpStatusCode.ServiceUnavailable, api.status)
        assertEquals("model_unavailable", api.code)
        assertEquals(emptyMap(), api.headers)
    }
}
