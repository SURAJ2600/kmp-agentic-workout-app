// The session clock and rest countdown tick once a second, but only while a screen collects the state
// (ActiveWorkoutStore shares it WhileSubscribed): nothing wakes the CPU in the background. The rest END is what is
// saved (active_session.rest_ends_at), never "seconds left", so a restart or a frozen app shows the right time.
// The lock-screen alert is not this ticker's job: RestAlarm asks the OS for it.
package app.yeahbuddy.workout

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.time.Clock

internal object RestTimer {
    private const val TICK_MS = 1000L

    /** The time now (epoch millis), then again on each whole second of [clock]. */
    fun ticks(clock: Clock): Flow<Long> = flow {
        while (true) {
            val now = clock.now().toEpochMilliseconds()
            emit(now)
            delay(TICK_MS - now % TICK_MS)
        }
    }
}
