// Runs OnDeviceTasks on the phone's model: only when it is ready now (Downloadable/Downloading count as unavailable,
// nothing is downloaded), within a time limit (3 s: it runs while a screen waits), and never throwing.
package app.yeahbuddy.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

class OnDeviceModel(private val engine: OnDeviceEngine, private val timeoutMs: Long = TIMEOUT_MS) {

    @Suppress("TooGenericExceptionCaught") // boundary: a platform model's failure must never reach the screen
    suspend fun availability(): OnDeviceAvailability = try {
        engine.availability()
    } catch (e: CancellationException) {
        throw e
    } catch (ignored: Exception) {
        OnDeviceAvailability.UNAVAILABLE
    }

    @Suppress("TooGenericExceptionCaught") // same boundary
    suspend fun <T> generate(task: OnDeviceTask<T>): OnDeviceResult<T> {
        if (availability() != OnDeviceAvailability.AVAILABLE) return OnDeviceResult.Unavailable
        val output = try {
            withTimeoutOrNull(timeoutMs) { engine.generateText(task.instructions, task.prompt) }
        } catch (e: CancellationException) {
            throw e
        } catch (ignored: Exception) {
            null
        }
        return output?.let { text -> task.accept(text)?.let { OnDeviceResult.Ok(it) } ?: OnDeviceResult.Rejected }
            ?: OnDeviceResult.Failed
    }

    companion object {
        const val TIMEOUT_MS = 3_000L
    }
}
