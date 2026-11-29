// FakeAiProvider: the fixed local reply and usage, and failures before or after some text (for fallback tests).
package app.yeahbuddy.server.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FakeAiProviderTest {

    private val hello = AiRequest(listOf(AiMessage.User("hello")))

    @Test
    fun `replies in three deltas with fixed usage and no cost`() = runTest {
        val events = FakeAiProvider().stream("fake/model", hello, 50).toList()

        val text = events.filterIsInstance<ProviderEvent.Text>()
        assertEquals(3, text.size)
        assertEquals("Hi from the local fake model.", text.joinToString("") { it.text })
        assertEquals(ProviderEvent.Done(FinishReason.STOP, 12, 8, null, "fake", null), events.last())
    }

    @Test
    fun `fails before any text for the configured model only, and records the calls`() = runTest {
        val fake = FakeAiProvider { model -> FakeFailure(ProviderError.SERVER).takeIf { model == "bad/model" } }

        val failure = assertFailsWith<ProviderException> { fake.stream("bad/model", hello, 50).toList() }
        val ok = fake.stream("good/model", hello, 50).toList()

        assertEquals(ProviderError.SERVER, failure.code)
        assertTrue(ok.last() is ProviderEvent.Done)
        assertEquals(listOf("bad/model", "good/model"), fake.calls)
    }

    @Test
    fun `fails mid-stream after the configured number of deltas`() = runTest {
        val seen = mutableListOf<ProviderEvent>()
        val fake = FakeAiProvider { FakeFailure(ProviderError.STREAM_ERROR, afterDeltas = 1) }

        val failure = assertFailsWith<ProviderException> { fake.stream("m/x", hello, 50).collect { seen += it } }

        assertEquals(ProviderError.STREAM_ERROR, failure.code)
        assertEquals(listOf<ProviderEvent>(ProviderEvent.Text("Hi from ")), seen)
    }

    @Test
    fun `fails after all text but before Done`() = runTest {
        val seen = mutableListOf<ProviderEvent>()
        val fake = FakeAiProvider { FakeFailure(ProviderError.TIMEOUT, afterDeltas = 3) }

        assertFailsWith<ProviderException> { fake.stream("m/x", hello, 50).collect { seen += it } }

        assertEquals(3, seen.size)
        assertTrue(seen.none { it is ProviderEvent.Done })
    }

    @Test
    fun `is cold - nothing is recorded until collected`() {
        val fake = FakeAiProvider()
        fake.stream("m/x", hello, 50)
        assertTrue(fake.calls.isEmpty())
    }

    @Test
    fun `local demo fails only models under local-fail`() {
        assertEquals(ProviderError.SERVER, localFakeFailure("local/fail-primary")?.error)
        assertEquals(null, localFakeFailure("google/gemini-3-flash"))
        assertEquals(null, localFakeFailure("demo/local-fallback"))
    }
}
