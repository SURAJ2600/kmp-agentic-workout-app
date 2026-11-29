// Writes a turn as Server-Sent Events (docs/plans/M10-interfaces.md §2): one frame per event, flushed at once, so
// each word reaches the phone as it is written; a ": ping" comment every [heartbeatMs] keeps proxies and the phone's
// socket timeout from closing a quiet stream. Frames come from the shared SseEventCodec: the data is one line of
// JSON (newlines inside text are escaped), so a reply containing "\n\nevent: done" can't fake an event.
package app.yeahbuddy.server.companion.turn

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.SseEventCodec
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respondBytesWriter
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

suspend fun ApplicationCall.respondSse(events: Flow<CompanionStreamEvent>, heartbeatMs: Long) {
    response.header(HttpHeaders.CacheControl, "no-cache")
    response.header(ACCEL_BUFFERING, "no") // nginx-style proxies: don't buffer the stream
    respondBytesWriter(ContentType.Text.EventStream) {
        val writing = Mutex() // a ping must never land inside a frame
        suspend fun ByteWriteChannel.send(frame: String) = writing.withLock {
            writeStringUtf8(frame)
            flush()
        }
        coroutineScope {
            val pings = launch {
                while (true) {
                    delay(heartbeatMs)
                    send(SseEventCodec.PING)
                }
            }
            try {
                events.collect { send(SseEventCodec.encode(it)) }
            } finally {
                pings.cancel()
            }
        }
    }
}

private const val ACCEL_BUFFERING = "X-Accel-Buffering"
