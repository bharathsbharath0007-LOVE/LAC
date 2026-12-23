package com.example.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SyncConnectionState(
    val isOnline: Boolean = true,
    val isFromCache: Boolean = false,
    val hasPendingWrites: Boolean = false
)

/**
 * Observes real device network connectivity via Android's [ConnectivityManager.NetworkCallback]
 * combined with live Firestore snapshot metadata (`fromCache`, `hasPendingWrites`).
 * Exposes both [isOnline] and [syncState] StateFlows so the UI accurately reflects offline/cache/sync status.
 */
class NetworkMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _syncState = MutableStateFlow(SyncConnectionState(isOnline = true))
    val syncState: StateFlow<SyncConnectionState> = _syncState.asStateFlow()

    private var registered = false

    private fun updateOnline(online: Boolean) {
        _isOnline.value = online
        _syncState.value = _syncState.value.copy(isOnline = online)
    }

    fun updateFirestoreMetadata(fromCache: Boolean, hasPendingWrites: Boolean) {
        val current = _syncState.value
        if (current.isFromCache != fromCache || current.hasPendingWrites != hasPendingWrites) {
            _syncState.value = current.copy(
                isFromCache = fromCache,
                hasPendingWrites = hasPendingWrites
            )
        }
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateOnline(checkCurrentlyOnline())
        }

        override fun onLost(network: Network) {
            updateOnline(checkCurrentlyOnline())
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            updateOnline(hasUsableInternet(networkCapabilities) || checkCurrentlyOnline())
        }

        override fun onUnavailable() {
            updateOnline(false)
        }
    }

    fun start() {
        if (registered) return
        val cm = connectivityManager ?: return
        updateOnline(checkCurrentlyOnline())
        runCatching {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            registered = true
        }.onFailure { err ->
            AppLogger.w("NetworkMonitor", "Could not register NetworkCallback: ${err.message}")
        }
    }

    fun stop() {
        if (!registered) return
        val cm = connectivityManager ?: return
        runCatching {
            cm.unregisterNetworkCallback(callback)
        }
        registered = false
    }

    fun refresh(): Boolean {
        val online = checkCurrentlyOnline()
        updateOnline(online)
        return online
    }

    private fun checkCurrentlyOnline(): Boolean {
        val cm = connectivityManager ?: return true
        return runCatching {
            val active = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
            hasUsableInternet(caps)
        }.getOrDefault(true)
    }

    companion object {
        fun isNetworkAvailable(context: Context): Boolean {
            val cm = context.applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            return runCatching {
                val active = cm.activeNetwork ?: return@runCatching false
                val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
                hasUsableInternet(caps)
            }.getOrDefault(false)
        }

        internal fun hasUsableInternet(caps: NetworkCapabilities): Boolean {
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val hasTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            return hasInternet && (validated || hasTransport)
        }
    }
}
