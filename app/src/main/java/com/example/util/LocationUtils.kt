package com.example.util

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

object LocationUtils {

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    /**
     * Fetches the user's current or best last-known GPS/network coordinates.
     * Returns null if permission is missing or location providers are disabled/unavailable.
     */
    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocationCoords(context: Context): Pair<Double, Double>? =
        withContext(Dispatchers.IO) {
            if (!hasLocationPermission(context)) return@withContext null
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return@withContext null

            val providers = listOf(
                LocationManager.FUSED_PROVIDER,
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )

            // Try fresh single location fix on Android 11+ (with quick 3.5s timeout so UI stays snappy)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val activeProvider = providers.firstOrNull { provider ->
                    runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)
                }
                if (activeProvider != null) {
                    val fresh = withTimeoutOrNull(3500L) {
                        suspendCancellableCoroutine<Location?> { cont ->
                            val signal = CancellationSignal()
                            cont.invokeOnCancellation { signal.cancel() }
                            runCatching {
                                lm.getCurrentLocation(
                                    activeProvider,
                                    signal,
                                    ContextCompat.getMainExecutor(context)
                                ) { loc ->
                                    if (cont.isActive) cont.resume(loc)
                                }
                            }.onFailure {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    }
                    if (fresh != null) {
                        return@withContext fresh.latitude to fresh.longitude
                    }
                }
            }

            // Fallback to most recent lastKnownLocation across enabled providers
            var best: Location? = null
            for (provider in providers) {
                val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
                if (best == null || loc.time > best.time) {
                    best = loc
                }
            }
            best?.let { it.latitude to it.longitude }
        }
}
