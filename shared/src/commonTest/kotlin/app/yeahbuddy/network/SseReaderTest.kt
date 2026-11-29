// The SSE line reader (M10 chat replies): frames, comments, multi-line data, and bodies that arrive in pieces that
// split lines and frames anywhere, as a real network delivers them.
package app.yeahbuddy.network

import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SseReaderTest {

    private fun parse(vararg lines: String): List<SseFrame> {
        val parser = SseFrameParser()
        return lines.mapNotNull { parser.line(it) }
    }

    @Test
    fun given_eventAndDataLines_when_aBlankLineFollows_then_oneFrame() {
        assertEquals(
            listOf(SseFrame("delta", """{"text":"Hi"}""")),
            parse("event: delta", """data: {"text":"Hi"}""", ""),
        )
    }

    @Test
    fun given_comments_when_read_then_ignored() {
        assertEquals(emptyList(), parse(": ping", ""))
        assertEquals(listOf(SseFrame("done", "x")), parse(": ping", "event: done", ": ping", "data: x", ""))
    }

    @Test
    fun given_severalDataLines_when_read_then_joinedWithNewlines() {
        assertEquals(listOf(SseFrame("message", "a\nb")), parse("data: a", "data:b", ""))
    }

    @Test
    fun given_aFrameWithoutData_when_dispatched_then_nothing_andTheNextFrameStartsClean() {
        val parser = SseFrameParser()
        assertNull(parser.line("event: delta"))
        assertNull(parser.line(""))
        parser.line("data: x")
        assertEquals(SseFrame("message", "x"), parser.line(""))
    }

    @Test
    fun given_aBodyInPiecesThatSplitLines_when_read_then_theSameFrames_andAnUnfinishedLastFrameIsDropped() = runTest {
        val body = ByteChannel(autoFlush = true)
        val pieces =
            listOf(
                "event: del",
                "ta\r\ndata: {\"te",
                "xt\":\"Hi\"}\r\n",
                "\r\n: ping\n\nevent: done\ndata: {}\n",
                "\n",
                "data: late",
            )
        launch {
            pieces.forEach {
                body.writeStringUtf8(it)
                yield()
            }
            body.flushAndClose()
        }
        val frames = mutableListOf<SseFrame>()

        body.readSseFrames { frames += it }

        assertEquals(listOf(SseFrame("delta", """{"text":"Hi"}"""), SseFrame("done", "{}")), frames)
    }
}
