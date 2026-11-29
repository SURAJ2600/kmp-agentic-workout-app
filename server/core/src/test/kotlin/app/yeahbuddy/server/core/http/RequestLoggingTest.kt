// One JSON log line per request with requestId, method, path, status and latency — never the query string.
package app.yeahbuddy.server.core.http

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.delay
import net.logstash.logback.encoder.LogstashEncoder
import org.slf4j.LoggerFactory
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RequestLoggingTest {

    /** Captures events; prepareForDeferredProcessing snapshots the MDC on the logging thread. */
    private class CapturingAppender : AppenderBase<ILoggingEvent>() {
        val events = CopyOnWriteArrayList<ILoggingEvent>()

        override fun append(event: ILoggingEvent) {
            event.prepareForDeferredProcessing()
            events += event
        }
    }

    private val logger = LoggerFactory.getLogger(REQUEST_LOGGER_NAME) as Logger
    private val appender = CapturingAppender()

    @BeforeTest
    fun attach() {
        appender.context = logger.loggerContext
        appender.start()
        logger.addAppender(appender)
    }

    @AfterTest
    fun detach() {
        logger.detachAppender(appender)
    }

    @Test
    fun requestLine_hasRequestIdMethodPathStatusLatency_andNoQueryString() = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            installPlugins()
            routing {
                get("/hello") {
                    delay(HANDLER_DELAY_MS) // so latency must be measured at the end, not as 0 at the start
                    call.respondText("hi")
                }
            }
        }

        client.get("/hello?token=secret-token-123") {
            header(HttpHeaders.XRequestId, "req-log-1")
            header(HttpHeaders.Authorization, "Bearer secret-jwt")
        }

        val event = awaitEvent()
        val mdc = event.mdcPropertyMap
        assertEquals("req-log-1", mdc["requestId"])
        assertEquals("GET", mdc["method"])
        assertEquals("/hello", mdc["path"])
        assertEquals("200", mdc["status"])
        val latency = assertNotNull(mdc["latencyMs"]?.toLongOrNull(), "latencyMs: ${mdc["latencyMs"]}")
        assertTrue(latency >= HANDLER_DELAY_MS, "latencyMs $latency should include the handler time")

        val json = LogstashEncoder().run {
            context = logger.loggerContext
            start()
            encode(event).decodeToString()
        }
        assertTrue(json.contains(""""requestId":"req-log-1""""), json)
        assertFalse(json.contains("secret-token-123"), json)
        assertFalse(json.contains("secret-jwt"), json)
    }

    // The request line is logged after the response is sent, so give it a moment to arrive.
    private fun awaitEvent(): ILoggingEvent {
        repeat(POLL_ATTEMPTS) {
            appender.events.firstOrNull()?.let { return it }
            Thread.sleep(POLL_DELAY_MS)
        }
        error("no request log line was written")
    }

    private companion object {
        const val POLL_ATTEMPTS = 100
        const val POLL_DELAY_MS = 20L
        const val HANDLER_DELAY_MS = 50L
    }
}
