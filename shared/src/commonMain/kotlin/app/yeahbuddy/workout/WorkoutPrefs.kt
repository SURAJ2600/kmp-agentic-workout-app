// Small workout flags kept in plain settings (SharedPreferences / NSUserDefaults). Its own wrapper on purpose, not
// AppSettings: M04 edits that file in parallel. Nothing personal here; kept across sign-out like the workouts.
package app.yeahbuddy.workout

import com.russhwolf.settings.Settings

class WorkoutPrefs(private val settings: Settings) {

    /** Called when a workout is finished (not discarded). */
    fun onWorkoutFinished() = settings.putBoolean(FINISHED_ONE, true)

    /**
     * True once: after the first finished workout, until [onNotificationPromptShown]. The rest-timer notification
     * pre-prompt (s-notif-prompt) is asked then, never at first launch.
     */
    fun notificationPromptDue(): Boolean =
        settings.getBoolean(FINISHED_ONE, false) && !settings.getBoolean(PROMPT_SHOWN, false)

    fun onNotificationPromptShown() = settings.putBoolean(PROMPT_SHOWN, true)

    private companion object {
        const val FINISHED_ONE = "workout.finished_one"
        const val PROMPT_SHOWN = "workout.notification_prompt_shown"
    }
}
