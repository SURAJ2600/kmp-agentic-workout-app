// Captures every log event (all loggers, DEBUG and up) while a block runs, so a test can prove what never reaches the
// logs. Like reading Logcat in a test, but in-process: a logback ListAppender on the root logger.
package app.yeahbuddy.server.ai

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

object LogCapture {
    /** Runs [block] and returns every captured line: message, arguments' text and any stack trace. */
    fun <T> capture(block: () -> T): Pair<T, List<String>> {
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val previousLevel = root.level
        root.level = Level.DEBUG
        root.addAppender(appender)
        try {
            val result = block()
            return result to appender.list.map { it.asText() }
        } finally {
            root.detachAppender(appender)
            root.level = previousLevel
            appender.stop()
        }
    }

    private fun ILoggingEvent.asText(): String =
        listOfNotNull(loggerName, formattedMessage, throwableProxy?.let(ThrowableProxyUtil::asString))
            .joinToString(" | ")
}
