package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.firebase.FirebaseUserProfileRepository
import com.example.firebase.MitrFirebase
import com.example.util.AppLogger
import com.example.util.MitrAnalytics
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Firebase Cloud Messaging service handling:
 * - Automatic FCM token refresh sync to `users/{uid}.fcmTokens`
 * - Separate Android notification channels (`mitr_critical` for Role/Payment alerts, `mitr_general` for others)
 * - Zero-crash permission check for Android 13+ (`POST_NOTIFICATIONS`)
 */
class MitrFirebaseMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        cacheFcmToken(applicationContext, token)
        val uid = runCatching { MitrFirebase.auth().currentUser?.uid }.getOrNull()
        if (uid.isNullOrBlank()) return
        serviceScope.launch {
            FirebaseUserProfileRepository(applicationContext).registerFcmToken(uid, token)
            AppLogger.d(TAG, "Synced refreshed FCM token for current user.")
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        ensureChannels(applicationContext)

        val title = message.notification?.title
            ?: message.data["title"]
            ?: getString(R.string.app_name)
        val body = message.notification?.body
            ?: message.data["body"]
            ?: ""
        if (body.isBlank() && title.isBlank()) return

        val priority = message.data["priority"].orEmpty().lowercase()
        val actionRoute = message.data["actionRoute"].orEmpty()
        val isHirePush = actionRoute.startsWith("hire:") || actionRoute.startsWith("managed_hire:")
        val channelId = when {
            isHirePush -> CHANNEL_HIRE_REQUESTS
            priority == "critical" -> CHANNEL_CRITICAL
            else -> CHANNEL_GENERAL
        }

        // Automatically acknowledge delivery for contractor -> labour hire requests
        if (isHirePush) {
            val uid = runCatching { MitrFirebase.auth().currentUser?.uid }.getOrNull()
            if (!uid.isNullOrBlank()) {
                serviceScope.launch {
                    runCatching {
                        val db = MitrFirebase.firestore(applicationContext)
                        if (actionRoute.startsWith("hire:")) {
                            val hireId = actionRoute.removePrefix("hire:").trim()
                            if (hireId.isNotBlank()) {
                                db.collection("hire_requests").document(hireId).update(
                                    mapOf(
                                        "deliveryStatus" to "DELIVERED",
                                        "deliveredAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                                        "updatedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                                    )
                                ).await()
                            }
                        } else if (actionRoute.startsWith("managed_hire:")) {
                            val reqId = actionRoute.removePrefix("managed_hire:").trim()
                            if (reqId.isNotBlank()) {
                                db.collection("hireRequests").document(reqId).update(
                                    mapOf(
                                        "deliveryStatus" to "DELIVERED",
                                        "deliveredAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                                        "updatedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                                    )
                                ).await()
                            }
                        }
                    }.onFailure { err ->
                        AppLogger.d(TAG, "Hire delivery ack skipped: ${err.message}")
                    }
                }
            }
        }

        MitrAnalytics.logEvent(
            "push_received",
            mapOf("channel" to channelId, "type" to message.data["type"].orEmpty().ifBlank { "system" })
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (actionRoute.isNotBlank()) {
                putExtra(EXTRA_ACTION_ROUTE, actionRoute)
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            message.messageId?.hashCode() ?: System.currentTimeMillis().toInt(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(
                if (channelId == CHANNEL_CRITICAL || channelId == CHANNEL_HIRE_REQUESTS) {
                    NotificationCompat.PRIORITY_HIGH
                } else {
                    NotificationCompat.PRIORITY_DEFAULT
                }
            )
            .build()

        runCatching {
            val notifId = (message.data["notificationId"] ?: message.messageId ?: System.currentTimeMillis().toString()).hashCode()
            NotificationManagerCompat.from(this).notify(notifId, notification)
        }.onFailure { err ->
            AppLogger.w(TAG, "Unable to post notification: ${err.message}")
        }
    }

    companion object {
        private const val TAG = "MitrFcmService"
        const val CHANNEL_CRITICAL = "mitr_critical"
        const val CHANNEL_HIRE_REQUESTS = "mitr_hire_requests"
        const val CHANNEL_GENERAL = "mitr_general"
        const val EXTRA_ACTION_ROUTE = "mitr_action_route"

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return

            val criticalChannel = NotificationChannel(
                CHANNEL_CRITICAL,
                "Critical Role & Payment Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Important contractor role status changes and labour payment alerts."
            }

            val hireChannel = NotificationChannel(
                CHANNEL_HIRE_REQUESTS,
                "Instant Hire Requests",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High-priority alerts when a contractor sends or responds to a hire request."
                enableVibration(true)
            }

            val generalChannel = NotificationChannel(
                CHANNEL_GENERAL,
                "Offers, Updates & Reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "General updates, work reminders, and community offers."
            }

            nm.createNotificationChannel(criticalChannel)
            nm.createNotificationChannel(hireChannel)
            nm.createNotificationChannel(generalChannel)
        }

        private const val PREFS_FCM_SYNC = "lac_fcm_sync_state"
        private const val KEY_QUOTA_BACKOFF_UNTIL = "too_many_registrations_backoff_until"
        private const val KEY_CACHED_FCM_TOKEN = "cached_fcm_token"
        private const val TOO_MANY_REGISTRATIONS_COOLDOWN_MS = 24L * 60L * 60L * 1000L

        @Volatile
        private var attemptedSyncUidInSession: String? = null

        internal fun getCachedFcmToken(context: Context): String? {
            return runCatching {
                context.getSharedPreferences(PREFS_FCM_SYNC, Context.MODE_PRIVATE)
                    .getString(KEY_CACHED_FCM_TOKEN, null)
                    ?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }

        internal fun cacheFcmToken(context: Context, token: String?) {
            runCatching {
                val editor = context.getSharedPreferences(PREFS_FCM_SYNC, Context.MODE_PRIVATE).edit()
                if (token.isNullOrBlank()) {
                    editor.remove(KEY_CACHED_FCM_TOKEN)
                } else {
                    editor.putString(KEY_CACHED_FCM_TOKEN, token)
                }
                editor.apply()
            }
        }

        fun canRequestPushToken(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return false
            }
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        internal fun isInQuotaBackoff(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_FCM_SYNC, Context.MODE_PRIVATE)
            return System.currentTimeMillis() < prefs.getLong(KEY_QUOTA_BACKOFF_UNTIL, 0L)
        }

        private fun recordQuotaBackoff(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_FCM_SYNC, Context.MODE_PRIVATE)
            prefs.edit()
                .putLong(KEY_QUOTA_BACKOFF_UNTIL, System.currentTimeMillis() + TOO_MANY_REGISTRATIONS_COOLDOWN_MS)
                .apply()
            runCatching {
                context.getSharedPreferences("com.google.firebase.messaging", Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean("auto_init", false)
                    .apply()
            }
        }

        private fun isTooManyRegistrationsError(err: Throwable): Boolean {
            var current: Throwable? = err
            while (current != null) {
                val msg = current.message.orEmpty()
                if (msg.contains("TOO_MANY_REGISTRATIONS", ignoreCase = true) ||
                    msg.contains("FIS_AUTH_ERROR", ignoreCase = true)
                ) {
                    return true
                }
                current = current.cause
            }
            return false
        }

        fun isSharedEmulatorDevice(): Boolean {
            val fingerprint = Build.FINGERPRINT.orEmpty().lowercase()
            val model = Build.MODEL.orEmpty().lowercase()
            val product = Build.PRODUCT.orEmpty().lowercase()
            val hardware = Build.HARDWARE.orEmpty().lowercase()
            val device = Build.DEVICE.orEmpty().lowercase()
            val board = Build.BOARD.orEmpty().lowercase()
            val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
            return fingerprint.startsWith("generic") ||
                fingerprint.contains("emulator") ||
                fingerprint.contains("test-keys") ||
                fingerprint.contains("vsoc") ||
                fingerprint.contains("cuttlefish") ||
                model.contains("emulator") ||
                model.contains("android sdk built for") ||
                model.contains("sdk_gphone") ||
                model.contains("cuttlefish") ||
                model.contains("google_sdk") ||
                product.contains("sdk_gphone") ||
                product.contains("emulator") ||
                product.contains("aosp_cf") ||
                product.contains("cf_x86") ||
                product.contains("cf_arm") ||
                product.contains("vbox") ||
                device.contains("vsoc") ||
                device.contains("generic") ||
                device.contains("emulator") ||
                hardware.contains("goldfish") ||
                hardware.contains("ranchu") ||
                hardware.contains("cutf") ||
                hardware.contains("qemu") ||
                board.contains("goldfish") ||
                board.contains("cutf") ||
                manufacturer.contains("genymotion")
        }

        /**
         * Ensures Firebase Messaging auto-init remains disabled on emulators or backoff devices
         * without instantiating FirebaseMessaging/FirebaseInstanceId.
         */
        fun disableAutoInitIfNeeded(context: Context) {
            val appContext = context.applicationContext
            if (isSharedEmulatorDevice() || isInQuotaBackoff(appContext)) {
                runCatching {
                    appContext.getSharedPreferences("com.google.firebase.messaging", Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean("auto_init", false)
                        .apply()
                }
            }
        }

        /**
         * Fetches the current device FCM registration token and persists it to `users/{uid}.fcmTokens`.
         * Guarded by notification permission, emulator check (avoids GMS TOO_MANY_REGISTRATIONS spam
         * on shared/Cuttlefish emulators where in-app Firestore listeners already deliver alerts),
         * per-session deduplication, and a 24h backoff if GMS returns TOO_MANY_REGISTRATIONS.
         */
        suspend fun syncCurrentFcmToken(context: Context, uid: String) {
            if (uid.isBlank()) return
            val appContext = context.applicationContext
            ensureChannels(appContext)
            disableAutoInitIfNeeded(appContext)
            if (isSharedEmulatorDevice()) return
            if (!canRequestPushToken(appContext)) return
            if (isInQuotaBackoff(appContext)) return
            if (attemptedSyncUidInSession == uid) return
            attemptedSyncUidInSession = uid

            runCatching {
                val messaging = FirebaseMessaging.getInstance()
                val token = messaging.token.await()
                if (!token.isNullOrBlank()) {
                    cacheFcmToken(appContext, token)
                    FirebaseUserProfileRepository(appContext).registerFcmToken(uid, token)
                }
            }.onFailure { err ->
                if (isTooManyRegistrationsError(err)) {
                    recordQuotaBackoff(appContext)
                    AppLogger.w(TAG, "FCM registration limit reached on this device; falling back to in-app Firestore notifications.")
                } else {
                    AppLogger.d(TAG, "FCM token sync deferred: ${err.message}")
                }
            }
        }
    }
}
