package app.aether

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the phone can reach the internet now, and over what, as Android tells it, kept up to date. */
class Online(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val _now = MutableStateFlow(check())
    val now: StateFlow<Boolean> = _now.asStateFlow()
    private val _cellular = MutableStateFlow(onCellular())

    /** True while the phone's way out is the mobile data (not a Wi-Fi or a cable): the cap for mobile data holds. */
    val cellular: StateFlow<Boolean> = _cellular.asStateFlow()

    init {
        runCatching {
            connectivity?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    _now.value = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    _cellular.value = cellular(capabilities)
                }

                override fun onLost(network: Network) {
                    _now.value = check()
                    _cellular.value = onCellular()
                }
            })
        }
    }

    private fun onCellular(): Boolean = runCatching {
        val network = connectivity?.activeNetwork ?: return false
        connectivity.getNetworkCapabilities(network)?.let(::cellular) == true
    }.getOrDefault(false)

    private fun cellular(capabilities: NetworkCapabilities): Boolean =
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)

    private fun check(): Boolean = runCatching {
        val network = connectivity?.activeNetwork ?: return false
        connectivity.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)
}
