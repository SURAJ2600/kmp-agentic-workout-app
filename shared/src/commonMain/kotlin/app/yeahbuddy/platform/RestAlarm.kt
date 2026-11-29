// The rest timer's alert when the phone is locked or the app is in the background. Shared code decides *when* (the
// rest end is saved in the DB, so it survives process death); each app decides *how*: Android a short foreground
// service + notification, iOS a local notification. Swift implements this interface directly (`IosRestAlarm`).
package app.yeahbuddy.platform

interface RestAlarm {
    /**
     * Alert at [endsAtMs] (UTC epoch millis) with [title] and [body] ("Rest done" / "Next: Barbell row, 80 kg × 8").
     * Calling it again replaces the pending alert (±15 s moves it): there is only ever one.
     */
    fun schedule(endsAtMs: Long, title: String, body: String)

    /** Drops the pending alert (Skip, un-ticking the set, finish, discard). Safe to call when none is pending. */
    fun cancel()
}

/** Tests and builds without an alarm (JVM): the in-app countdown still works, nothing alerts when locked. */
object NoopRestAlarm : RestAlarm {
    override fun schedule(endsAtMs: Long, title: String, body: String) = Unit

    override fun cancel() = Unit
}
