// M06: is the phone online? ConnectivityManager calls us back whenever the default network (Wi-Fi, mobile data)
// comes, changes or goes. The shared SyncScheduler watches it to send what piled up offline the moment the network is
// back; Profile › Account reads [online] for "Not backed up yet — you're offline".
// "Online" = the default network can reach the internet (NET_CAPABILITY_INTERNET). Not "validated": that needs a
// public check server, and the dev emulator talks to the local API (10.0.2.2) without one.
package app.yeahbuddy.android.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import app.yeahbuddy.platform.Connectivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

/** What the UI needs from the network monitor (a fake in tests). */
interface NetworkStatus {
    val online: StateFlow<Boolean>
}

class AndroidConnectivity(context: Context) :
    Connectivity,
    NetworkStatus {
    private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val _online = MutableStateFlow(isOnlineNow())
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
    override val online: StateFlow<Boolean> = _online.asStateFlow()

    init {
        manager?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                    update(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))

                override fun onLost(network: Network) = update(false)
            },
        )
    }

    override fun watch(onChange: (online: Boolean) -> Unit) {
        listeners += onChange
        onChange(_online.value)
    }

    private fun update(online: Boolean) {
        if (_online.value == online) return
        _online.value = online
        listeners.forEach { it(online) }
    }

    // No service (never on a phone): don't claim "offline".
    private fun isOnlineNow(): Boolean = manager?.let {
        it.getNetworkCapabilities(it.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } ?: true
}
