package app.yeahbuddy.testing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Polls [condition] on real time until it holds (fails after 5 s). For work that finishes on another thread,
 * like MockEngine requests, which the test scheduler's virtual time can't wait for.
 */
suspend fun awaitUntil(condition: () -> Boolean) = withContext(Dispatchers.Default) {
    withTimeout(5_000) {
        while (!condition()) delay(5)
    }
}
