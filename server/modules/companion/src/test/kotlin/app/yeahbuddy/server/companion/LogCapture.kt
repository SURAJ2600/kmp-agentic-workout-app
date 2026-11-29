// Captures every log line (all loggers, at [level] and up) while a block runs, so a test can prove what never reaches
// the logs. Same idea as the ai module's LogCapture, plus a level: WARN is what production runs third-party code at.
package app.yeahbuddy.server.companion

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

object LogCapture {
    fun <T> capture(level: Level = Level.DEBUG, block: () -> T): Pair<T, List<String>> {
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val previousLevel = root.level
        root.level = level
        root.addAppender(appender)
        try {
            return block() to appender.list.map { it.asText() }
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
