package com.aegis.chat.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Connect now" requests consumed by the UI layer.
 *
 * The socket is collected in a `LaunchedEffect`; bumping [epoch] cancels and
 * re-opens it. Two producers:
 *  - [NetworkMonitor] when a usable network appears (Wi-Fi comes back, mobile data
 *    toggles on, VPN connects). The in-socket backoff would otherwise sit out its
 *    remaining delay — up to a minute on a bad day.
 *  - [com.aegis.chat.service.ConnectionService]'s watchdog, which walks
 *    [ReconnectBackoff] while the socket stays down, so the real retry cadence is
 *    1s → 2s → 4s → … → 60s even though the socket's own loop has its own idea.
 */
object ReconnectSignal {

    private val _epoch = MutableStateFlow(0)
    val epoch: StateFlow<Int> = _epoch.asStateFlow()

    fun requestReconnect() {
        _epoch.value = _epoch.value + 1
    }
}

/**
 * App-wide network observer (one `NetworkCallback` per process, no service
 * needed, no battery cost worth mentioning).
 *
 * `ACCESS_NETWORK_STATE` reaches the merged manifest through WorkManager's own
 * manifest, so [attach] normally succeeds; every Android call is wrapped in
 * `runCatching` because a stripped OEM build may still throw a
 * `SecurityException`, and losing the callback must never crash the app — the
 * socket's own backoff keeps working without it.
 */
object NetworkMonitor {

    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    @Volatile
    private var registered = false

    /** Idempotent; safe to call from every `LaunchedEffect(Unit)`. */
    fun attach(context: Context) {
        if (registered) return
        val app = context.applicationContext
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        _online.value = isOnline(app)
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                manager.registerDefaultNetworkCallback(callback)
            } else {
                manager.registerNetworkCallback(
                    NetworkRequest.Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build(),
                    callback,
                )
            }
        }.isSuccess
        registered = started
    }

    /** True when a validated/available network currently exists. */
    fun isOnline(context: Context): Boolean {
        val manager = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        return runCatching {
            val active = manager.activeNetwork ?: return@runCatching false
            val caps = manager.getNetworkCapabilities(active) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            onNetworkUsable()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities,
        ) {
            // A Wi-Fi that is associated but has no internet flips here.
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                onNetworkUsable()
            }
        }

        override fun onLost(network: Network) {
            _online.value = false
            if (LinkStatusStore.snapshot().phase == LinkPhase.Online) {
                LinkStatusStore.onDropped(hasNetwork = false)
            }
        }

        override fun onUnavailable() {
            _online.value = false
        }
    }

    private fun onNetworkUsable() {
        _online.value = true
        LinkStatusStore.onNetworkAvailable()
        // Reconnect right away: a bearer change is exactly the moment a stale
        // socket is guaranteed to be dead (mobile → Wi-Fi, VPN up, captive portal).
        ReconnectSignal.requestReconnect()
    }
}
