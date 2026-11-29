// Decides where each AI job runs (PRD addendum: on-device vs OpenRouter). M10 has one on-device job, the workout
// summary line; anything not possible on the phone right now is simply hidden (the chat goes to the server instead).
package app.yeahbuddy.ai

import app.yeahbuddy.workout.WorkoutSummary

class AiRouter(private val onDevice: OnDeviceModel) {
    /** The summary screen's one-line recap, written on the phone; null = hide the line. */
    suspend fun workoutSummaryLine(s: WorkoutSummary): String? =
        (onDevice.generate(SummarizeWorkout(s)) as? OnDeviceResult.Ok)?.value
}
