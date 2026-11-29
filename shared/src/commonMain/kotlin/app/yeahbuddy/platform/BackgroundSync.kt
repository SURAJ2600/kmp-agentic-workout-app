// M06: sync work the OS runs when the app isn't open (or was killed). Shared code decides *when* a sync is wanted
// (SyncScheduler); each app decides *how*: Android WorkManager, iOS BGTaskScheduler / beginBackgroundTask. Every job
// ends by calling SyncScheduler.syncInBackground(). Swift implements this interface directly (`IosBackgroundSync`).
package app.yeahbuddy.platform

interface BackgroundSync {
    /** A change was saved. Android: unique one-time work "sync" (CONNECTED, 10 s delay, REPLACE). iOS: nothing. */
    fun scheduleSoon()

    /** A workout was finished. Android: expedited one-time work. iOS: beginBackgroundTask (~30 s) around the sync. */
    fun scheduleNow()

    /**
     * An account may sync this phone's data. Android: periodic work every 12 h (CONNECTED, battery not low).
     * iOS: BGAppRefreshTask `app.yeahbuddy.sync`, earliest in 4 h.
     */
    fun schedulePeriodic()

    /** Signed out, or the data isn't this account's: cancel every scheduled sync job. */
    fun cancelAll()
}

/** Tests and builds without a background scheduler (JVM): only the in-app triggers sync. */
object NoBackgroundSync : BackgroundSync {
    override fun scheduleSoon() = Unit

    override fun scheduleNow() = Unit

    override fun schedulePeriodic() = Unit

    override fun cancelAll() = Unit
}
