package app.aether

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/**
 * Which way Shiny reaches the internet when the Wi-Fi doesn't. A phone left on a Wi-Fi with no internet (or too
 * weak to carry any) stays on it, and a song that isn't kept can't play: then Shiny offers the mobile data, and
 * once a Wi-Fi with internet is back, it goes back to it by itself. With no network at all, it offers the phone's
 * own switches for Wi-Fi and data. Nothing here turns mobile data on: Android leaves that to the listener.
 */
class NetworkChoice(context: Context, private val http: OkHttpClient) {
    enum class Offer {
        /** Nothing to offer: the connection works, or Shiny is already on the mobile data. */
        None,
        /** On a Wi-Fi without internet: the mobile data can carry the music meanwhile. */
        UseMobile,
        /** No network at all: the phone's switches for Wi-Fi and mobile data. */
        TurnOn,
    }

    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val _offer = MutableStateFlow(Offer.None)
    val offer: StateFlow<Offer> = _offer.asStateFlow()
    private val _onMobile = MutableStateFlow(false)
    /** True while Shiny goes through the mobile data because the Wi-Fi had no internet. */
    val onMobile: StateFlow<Boolean> = _onMobile.asStateFlow()
    private var cellular: ConnectivityManager.NetworkCallback? = null
    private var sayTo: (String) -> Unit = {}
    /** Android's network answers come on a thread of their own; notes and what follows them, on the main one. */
    private val main = Handler(Looper.getMainLooper())
    private fun said(words: String) = main.post { sayTo(words) }

    init {
        runCatching {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = look()
                override fun onLost(network: Network) = look()
                override fun onAvailable(network: Network) = look()
            })
            // A Wi-Fi that does reach the internet: back to it, from the mobile data.
            val wifi = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                .build()
            connectivity.registerNetworkCallback(wifi, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { if (_onMobile.value) backToWifi() }
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if (_onMobile.value && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) backToWifi()
                }
            })
        }
        look()
    }

    /** Where Shiny's short notes go ("De vuelta en Wi-Fi"). */
    fun onSay(say: (String) -> Unit) { sayTo = say }

    private fun look() {
        val caps = runCatching { connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) } }.getOrNull()
        _offer.value = when {
            _onMobile.value -> Offer.None
            caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> Offer.TurnOn
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> Offer.UseMobile
            else -> Offer.None
        }
    }

    /**
     * Shiny's own connections go through the mobile data until a Wi-Fi with internet is back. [done] says whether it
     * could: with the mobile data switched off, the phone's switches are opened instead.
     */
    fun useMobile(done: (Boolean) -> Unit) {
        if (_onMobile.value) return done(true)
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                connectivity.bindProcessToNetwork(network)
                // Connections already open still run over the Wi-Fi that carries nothing: dropped, so new ones are made.
                http.connectionPool.evictAll()
                _onMobile.value = true
                look()
                said("Usando datos móviles hasta que vuelva el Wi-Fi")
                main.post { done(true) }
            }

            override fun onUnavailable() {
                cellular = null
                said("Los datos móviles están apagados")
                openSwitches()
                main.post { done(false) }
            }

            override fun onLost(network: Network) {
                if (_onMobile.value) leaveMobile()
            }
        }
        cellular = callback
        runCatching { connectivity.requestNetwork(request, callback, MobileWaitMs) }.onFailure { done(false) }
    }

    /** The phone's own switches for Wi-Fi and mobile data, as a sheet over Shiny where Android has one. */
    fun openSwitches() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else Intent(Settings.ACTION_WIRELESS_SETTINGS)
        runCatching { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun backToWifi() {
        leaveMobile()
        said("De vuelta en Wi-Fi")
    }

    private fun leaveMobile() {
        connectivity.bindProcessToNetwork(null)
        cellular?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        cellular = null
        http.connectionPool.evictAll()
        _onMobile.value = false
        look()
    }

    private companion object {
        /** How long to wait for the mobile data to come up before saying it's off. */
        const val MobileWaitMs = 10_000
    }
}
