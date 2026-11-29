// Reads a Server-Sent Events body (M10 chat replies) line by line: `event: <name>` and `data: <text>` lines build a
// frame, a blank line hands it over, `: …` lines are comments (the server's `: ping` keep-alive). Several `data:` lines
// join with "\n", as the SSE spec says. Like OkHttp's EventSource, minus reconnects: the chat store decides those.
package app.yeahbuddy.network

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line

/** One SSE frame: its `event` name ("message" when it had none) and its `data` lines joined with "\n". */
internal data class SseFrame(val event: String, val data: String)

/** Feeds lines (without their line ending) and returns a frame when a blank line completes one. */
internal class SseFrameParser {
    private var event: String? = null
    private val data = StringBuilder()
    private var hasData = false

    fun line(line: String): SseFrame? {
        if (line.isEmpty()) return dispatch()
        if (!line.startsWith(":")) field(line)
        return null
    }

    private fun field(line: String) {
        val colon = line.indexOf(':')
        val name = if (colon < 0) line else line.substring(0, colon)
        val value = if (colon < 0) "" else line.substring(colon + 1).removePrefix(" ")
        when (name) {
            "event" -> event = value

            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }

            else -> Unit // id, retry and unknown fields: not used
        }
    }

    private fun dispatch(): SseFrame? {
        val frame = if (hasData) SseFrame(event ?: DEFAULT_EVENT, data.toString()) else null
        event = null
        data.clear()
        hasData = false
        return frame
    }

    private companion object {
        const val DEFAULT_EVENT = "message"
    }
}

/** Reads [this] body to its end, handing over each complete frame. A last frame without a blank line is dropped. */
internal suspend fun ByteReadChannel.readSseFrames(onFrame: suspend (SseFrame) -> Unit) {
    val parser = SseFrameParser()
    while (true) {
        val line = readUTF8Line() ?: break
        parser.line(line)?.let { onFrame(it) }
    }
}
