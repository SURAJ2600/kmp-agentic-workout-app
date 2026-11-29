// One pending rest alert, carried in Intent extras between AndroidRestAlarm, RestTimerService and RestAlarmReceiver.
package app.yeahbuddy.android.workout

import android.content.Intent

data class RestAlert(val endsAtMs: Long, val title: String, val body: String) {

    fun into(intent: Intent): Intent = intent
        .putExtra(EXTRA_ENDS_AT, endsAtMs)
        .putExtra(EXTRA_TITLE, title)
        .putExtra(EXTRA_BODY, body)

    companion object {
        private const val EXTRA_ENDS_AT = "app.yeahbuddy.rest.ENDS_AT"
        private const val EXTRA_TITLE = "app.yeahbuddy.rest.TITLE"
        private const val EXTRA_BODY = "app.yeahbuddy.rest.BODY"

        /** Null when the intent doesn't carry a whole alert. */
        fun from(intent: Intent?): RestAlert? {
            val endsAt = intent?.getLongExtra(EXTRA_ENDS_AT, 0L) ?: return null
            val title = intent.getStringExtra(EXTRA_TITLE)
            val body = intent.getStringExtra(EXTRA_BODY)
            return if (endsAt > 0 && title != null && body != null) RestAlert(endsAt, title, body) else null
        }
    }
}
