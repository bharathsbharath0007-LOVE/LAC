package com.example.firebase

import android.content.Context
import android.content.Intent
import com.example.R
import com.example.configureAppCheck
import com.example.util.AppLogger
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Centralized Firebase entrypoint for LAC.
 * - Always resolves the provisioned named Firestore database (`R.string.firestore_database_id`)
 * - Enables bounded offline persistence (40 MB cache) for low-end devices & weak networks
 * - App Check itself is configured synchronously in `MainActivity.onCreate()` before `setContent`.
 */
object MitrFirebase {

    private const val TAG = "MitrFirebase"
    private const val FUNCTIONS_REGION = "asia-south1"
    private const val OFFLINE_CACHE_SIZE_BYTES = 40L * 1024L * 1024L

    @Volatile
    private var persistenceConfigured = false

    fun initialize(context: Context, launchIntent: Intent? = null) {
        configureAppCheck(context, launchIntent)
        initializeSecondaryServices(context)
    }

    /**
     * Runs non-blocking Firebase secondary setup (FCM emulator guard + Firestore offline cache)
     * off the first UI frame after App Check has already been installed in `MainActivity.onCreate()`.
     */
    fun initializeSecondaryServices(context: Context) {
        val appContext = context.applicationContext
        com.example.notifications.MitrFirebaseMessagingService.disableAutoInitIfNeeded(appContext)
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }
        configureFirestoreOfflinePersistence(appContext)
    }

    private fun configureFirestoreOfflinePersistence(appContext: Context) {
        if (persistenceConfigured) return
        synchronized(this) {
            if (persistenceConfigured) return
            runCatching {
                val db = firestore(appContext)
                val settings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(
                        PersistentCacheSettings.newBuilder()
                            .setSizeBytes(OFFLINE_CACHE_SIZE_BYTES)
                            .build()
                    )
                    .build()
                db.firestoreSettings = settings
                persistenceConfigured = true
                AppLogger.d(TAG, "Firestore offline persistence enabled (40 MB cache).")
            }.onFailure { err ->
                // Safe if Firestore was already accessed before settings update
                persistenceConfigured = true
                AppLogger.w(TAG, "Firestore settings already initialized: ${err.message}")
            }
        }
    }

    private const val DEFAULT_FIRESTORE_DB = "(default)"

    /**
     * Resolves the provisioned Firestore database ID from `R.string.firestore_database_id`.
     */
    internal fun resolveFirestoreDatabaseId(rawDbId: String?): String {
        val trimmed = rawDbId?.trim().orEmpty()
        return trimmed.ifEmpty { DEFAULT_FIRESTORE_DB }
    }

    /**
     * Returns the provisioned named Firestore database (`R.string.firestore_database_id`).
     */
    fun firestore(context: Context): FirebaseFirestore {
        val appContext = context.applicationContext
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }
        val dbId = resolveFirestoreDatabaseId(appContext.getString(R.string.firestore_database_id))
        return FirebaseFirestore.getInstance(dbId)
    }

    fun auth(): FirebaseAuth = Firebase.auth

    fun functions(): FirebaseFunctions = FirebaseFunctions.getInstance(FUNCTIONS_REGION)

    fun authStateFlow(firebaseAuth: FirebaseAuth = auth()): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { fa ->
            trySend(fa.currentUser)
        }
        firebaseAuth.addAuthStateListener(listener)
        awaitClose { firebaseAuth.removeAuthStateListener(listener) }
    }
}
