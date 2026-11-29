package app.yeahbuddy.testing

import app.yeahbuddy.platform.RestAlarm

/** Records what the shared code asked the platform alarm to do. [pending] = the alert that would still fire. */
class FakeRestAlarm : RestAlarm {
    data class Alert(val endsAtMs: Long, val title: String, val body: String)

    val scheduled = mutableListOf<Alert>()
    var cancels = 0
        private set
    var pending: Alert? = null
        private set

    override fun schedule(endsAtMs: Long, title: String, body: String) {
        Alert(endsAtMs, title, body).also {
            scheduled += it
            pending = it
        }
    }

    override fun cancel() {
        cancels++
        pending = null
    }
}
