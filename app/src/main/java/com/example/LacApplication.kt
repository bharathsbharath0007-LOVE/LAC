package com.example

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.StrictMode
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.example.util.AppLogger
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Application subclass for LAC configuring:
 * - StrictMode (debug builds only, log-only so dev stays smooth)
 * - Coil bounded memory (20% RAM) & disk (50 MB) caching with RGB_565 on low-RAM devices
 * - Global uncaught exception hook forwarding fatal context to Firebase Crashlytics
 *
 * NOTE: Firebase App Check is intentionally initialized in MainActivity.onCreate()
 * (never here) so debug-token launch extras are applied before the first Firebase call.
 */
class LacApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        com.example.notifications.MitrFirebaseMessagingService.disableAutoInitIfNeeded(this)
        if (BuildConfig.DEBUG) {
            enableStrictMode()
        }
        installCrashlyticsHandler()
    }

    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyLog()
                .build()
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedClosableObjects()
                .detectActivityLeaks()
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        detectContentUriWithoutPermission()
                    }
                }
                .penaltyLog()
                .build()
        )
    }

    private fun installCrashlyticsHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val crashlytics = FirebaseCrashlytics.getInstance()
                crashlytics.setCustomKey("thread_name", thread.name)
                crashlytics.setCustomKey("is_debug", BuildConfig.DEBUG)
                crashlytics.log("Uncaught exception on ${thread.name}: ${throwable.javaClass.simpleName}")
                crashlytics.recordException(throwable)
            }.onFailure {
                AppLogger.e("LacApp", "Crashlytics record failed", it)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    override fun newImageLoader(): ImageLoader {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice == true
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(if (isLowRam) 0.15 else 0.22)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(50L * 1024L * 1024L)
                    .build()
            }
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .allowRgb565(isLowRam)
            .crossfade(true)
            .respectCacheHeaders(true)
            .build()
    }
}
