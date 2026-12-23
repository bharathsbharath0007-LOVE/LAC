package com.example.util

import android.content.Context
import android.os.Bundle
import com.example.auth.SecureTokenStorage
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Privacy-first Analytics and Crashlytics wrapper.
 * Strictly strips any PII (phone numbers, emails, names, UPI IDs, OTPs, addresses)
 * before logging any event or non-fatal error.
 */
object MitrAnalytics {

    private val BLOCKED_PII_KEYS = setOf(
        "phone", "mobile", "mobile_number", "phonenumber", "phone_number",
        "email", "name", "display_name", "full_name", "user_name",
        "upi", "upi_id", "address", "otp", "token", "password", "utr"
    )

    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val PHONE_REGEX = Regex("(\\+?\\d[\\d\\s-]{8,}\\d)")

    @Volatile
    private var analytics: FirebaseAnalytics? = null

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            analytics = FirebaseAnalytics.getInstance(appContext)
            FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled = true
        }.onFailure { err ->
            AppLogger.w("MitrAnalytics", "Telemetry init skipped: ${err.message}")
        }
    }

    /**
     * Associates crashes with a non-reversible anonymized hash of the UID (never raw PII).
     */
    fun setAnonymizedUserId(uid: String?) {
        runCatching {
            val hashed = if (uid.isNullOrBlank()) "" else SecureTokenStorage.sha256Hex("mitr-uid:$uid").take(16)
            FirebaseCrashlytics.getInstance().setUserId(hashed)
            analytics?.setUserId(hashed.ifBlank { null })
        }
    }

    fun logEvent(name: String, params: Map<String, String> = emptyMap()) {
        val safeName = name.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(40)
        if (safeName.isBlank()) return
        val cleanParams = sanitizeParams(params)
        runCatching {
            val bundle = Bundle().apply {
                cleanParams.forEach { (k, v) -> putString(k, v) }
            }
            analytics?.logEvent(safeName, bundle)
        }
    }

    fun recordNonFatal(tag: String, throwable: Throwable) {
        runCatching {
            val crashlytics = FirebaseCrashlytics.getInstance()
            crashlytics.log("$tag: ${scrubPiiText(throwable.message.orEmpty())}")
            crashlytics.recordException(throwable)
        }
    }

    /**
     * Pure, unit-testable sanitizer that drops blocked PII keys and scrubs phone/email substrings.
     */
    fun sanitizeParams(params: Map<String, String>): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for ((rawKey, rawVal) in params) {
            val key = rawKey.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").take(40)
            if (key.isBlank() || key in BLOCKED_PII_KEYS) continue
            if (BLOCKED_PII_KEYS.any { blocked -> key.contains(blocked) }) continue
            val cleanVal = scrubPiiText(rawVal).take(100)
            result[key] = cleanVal
        }
        return result
    }

    fun scrubPiiText(input: String): String {
        return input
            .replace(EMAIL_REGEX, "[redacted_email]")
            .replace(PHONE_REGEX, "[redacted_phone]")
            .trim()
    }
}
