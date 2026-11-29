// DEV BUILDS ONLY (src/dev). The rest length a test-setup link asked for (`rest=5`), kept in the app's own
// preferences so it survives the app being killed mid-flow and is wiped with the app's data (Maestro clearState).
// Nothing saved = the real rest rules, so a dev build used by hand rests for real.
package app.yeahbuddy.android.testsetup

import android.content.Context
import app.yeahbuddy.workout.RestOverride

internal class DevRestOverride(context: Context) : RestOverride {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(seconds: Int?) {
        val editor = prefs.edit()
        if (seconds == null) editor.remove(KEY) else editor.putInt(KEY, seconds)
        editor.commit() // at once: the app may be killed right after the setup (a flow's stopApp)
    }

    override fun seconds(): Int? = if (prefs.contains(KEY)) prefs.getInt(KEY, 0) else null

    private companion object {
        const val PREFS = "e2e_test_setup"
        const val KEY = "rest_seconds"
    }
}
