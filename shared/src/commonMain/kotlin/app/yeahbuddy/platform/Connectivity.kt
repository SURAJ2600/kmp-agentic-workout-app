// M06: is the phone online? Sync uses the "offline → online" moment to send what piled up while offline. Each app
// watches the network its own way: Android a ConnectivityManager callback, iOS NWPathMonitor. Swift implements this
// interface directly (`IosConnectivity`).
package app.yeahbuddy.platform

interface Connectivity {
    /**
     * Starts watching (called once, at app start). Call [onChange] with the current state at once, then on every
     * change, from any thread.
     */
    fun watch(onChange: (online: Boolean) -> Unit)
}

/** Tests and builds without a network monitor (JVM): always "online"; an offline sync just fails and backs off. */
object AssumeOnline : Connectivity {
    override fun watch(onChange: (online: Boolean) -> Unit) = onChange(true)
}
