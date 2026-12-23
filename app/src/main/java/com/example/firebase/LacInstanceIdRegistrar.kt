package com.example.firebase

import androidx.annotation.Keep
import com.example.notifications.MitrFirebaseMessagingService
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.components.Component
import com.google.firebase.components.ComponentRegistrar
import com.google.firebase.components.Dependency
import com.google.firebase.iid.FirebaseInstanceId
import com.google.firebase.iid.Registrar
import com.google.firebase.iid.internal.FirebaseInstanceIdInternal
import com.google.firebase.inject.Provider
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Replaces the deprecated eager `com.google.firebase.iid.Registrar` (pulled in transitively by
 * `firebase-functions:23.0.0` via `firebase-iid:21.1.0`) with a lazy, quota-safe wrapper.
 *
 * Why this exists:
 * - `com.google.firebase.iid.Registrar` marks `FirebaseInstanceId` as `alwaysEager()`, so it
 *   runs `SyncTask` on app startup even when `firebase_messaging_auto_init_enabled="false"`.
 * - `FirebaseFunctions`'s `FirebaseContextProvider` calls `FirebaseInstanceIdInternal.getToken()`
 *   on every callable request; the stock `FirebaseInstanceId.getToken()` unconditionally triggers
 *   `startSync()` -> `SyncTask` -> GMS `TOO_MANY_REGISTRATIONS` on shared emulators.
 * - On real physical devices, `FirebaseInstanceId` is still initialized lazily the first time
 *   `FirebaseMessaging.getInstance().token` is requested, preserving push notifications.
 */
@Keep
class LacInstanceIdRegistrar : ComponentRegistrar {

    override fun getComponents(): List<Component<*>> {
        val stockComponents = Registrar().components
        val fiidQualified = com.google.firebase.components.Qualified.unqualified(FirebaseInstanceId::class.java)
        val stockIidComponent = stockComponents.firstOrNull { component ->
            component.providedInterfaces.contains(fiidQualified)
        }
        val versionComponent = stockComponents.firstOrNull { component ->
            !component.isValue
        }

        val lazyIidComponent = if (stockIidComponent != null) {
            Component.builder(FirebaseInstanceId::class.java).apply {
                stockIidComponent.dependencies.forEach { add(it) }
                factory { container ->
                    @Suppress("UNCHECKED_CAST")
                    (stockIidComponent.factory.create(container) as FirebaseInstanceId)
                }
            }.build()
        } else {
            null
        }

        val safeInternalComponent = Component.builder(FirebaseInstanceIdInternal::class.java)
            .add(Dependency.required(FirebaseApp::class.java))
            .apply {
                if (lazyIidComponent != null) {
                    add(Dependency.requiredProvider(FirebaseInstanceId::class.java))
                }
            }
            .factory { container ->
                val app = container.get(FirebaseApp::class.java)
                val fiidProvider: Provider<FirebaseInstanceId>? = if (lazyIidComponent != null) {
                    container.getProvider(FirebaseInstanceId::class.java)
                } else {
                    null
                }
                SafeFirebaseInstanceIdInternal(app, fiidProvider)
            }
            .build()

        return buildList {
            if (lazyIidComponent != null) add(lazyIidComponent)
            add(safeInternalComponent)
            if (versionComponent != null) add(versionComponent)
        }
    }
}

private class SafeFirebaseInstanceIdInternal(
    private val app: FirebaseApp,
    private val fiidProvider: Provider<FirebaseInstanceId>?,
) : FirebaseInstanceIdInternal {

    private val initialized = AtomicBoolean(false)
    private val pendingListeners = CopyOnWriteArrayList<FirebaseInstanceIdInternal.NewTokenListener>()

    @Volatile
    private var realFiid: FirebaseInstanceId? = null

    private fun shouldBlockSync(): Boolean {
        val context = app.applicationContext
        return MitrFirebaseMessagingService.isSharedEmulatorDevice() ||
            MitrFirebaseMessagingService.isInQuotaBackoff(context)
    }

    private fun getOrCreateRealFiid(): FirebaseInstanceId? {
        if (shouldBlockSync()) return null
        realFiid?.let { return it }
        val provider = fiidProvider ?: return null
        synchronized(this) {
            realFiid?.let { return it }
            if (shouldBlockSync()) return null
            val created = provider.get()
            realFiid = created
            initialized.set(true)
            // Forward any listeners registered by FirebaseMessaging during startup
            pendingListeners.forEach { listener ->
                runCatching {
                    val internalMethod = created.javaClass.getDeclaredMethod(
                        "addNewTokenListener",
                        FirebaseInstanceIdInternal.NewTokenListener::class.java
                    )
                    internalMethod.isAccessible = true
                    internalMethod.invoke(created, listener)
                }
            }
            pendingListeners.clear()
            return created
        }
    }

    override fun getId(): String {
        val fiid = realFiid ?: return ""
        return fiid.id
    }

    override fun getToken(): String? {
        // Never trigger FirebaseInstanceId.startSync() / SyncTask from FirebaseFunctions calls.
        return MitrFirebaseMessagingService.getCachedFcmToken(app.applicationContext)
    }

    override fun getTokenTask(): Task<String> {
        val cached = MitrFirebaseMessagingService.getCachedFcmToken(app.applicationContext)
        if (!cached.isNullOrBlank()) {
            return Tasks.forResult(cached)
        }
        if (shouldBlockSync()) {
            return Tasks.forException(IOException("FCM registration disabled on shared emulator or quota backoff"))
        }
        val fiid = getOrCreateRealFiid()
            ?: return Tasks.forException(IOException("FirebaseInstanceId unavailable"))
        return fiid.instanceId.continueWith { task ->
            if (!task.isSuccessful) {
                throw task.exception ?: IOException("Failed to retrieve instance ID token")
            }
            val token = task.result?.token
            if (!token.isNullOrBlank()) {
                MitrFirebaseMessagingService.cacheFcmToken(app.applicationContext, token)
            }
            token
        }
    }

    @Throws(IOException::class)
    override fun deleteToken(authorizedEntity: String, scope: String) {
        MitrFirebaseMessagingService.cacheFcmToken(app.applicationContext, null)
        val fiid = realFiid ?: return
        fiid.deleteToken(authorizedEntity, scope)
    }

    override fun addNewTokenListener(listener: FirebaseInstanceIdInternal.NewTokenListener) {
        val fiid = realFiid
        if (fiid != null && initialized.get()) {
            runCatching {
                val internalMethod = fiid.javaClass.getDeclaredMethod(
                    "addNewTokenListener",
                    FirebaseInstanceIdInternal.NewTokenListener::class.java
                )
                internalMethod.isAccessible = true
                internalMethod.invoke(fiid, listener)
            }
        } else {
            pendingListeners.add(listener)
        }
    }
}
