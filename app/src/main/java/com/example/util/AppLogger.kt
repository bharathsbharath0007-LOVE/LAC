package com.example.util

import android.util.Log
import com.example.BuildConfig

/**
 * Private developer logger and user-facing error sanitizer.
 * - Debug/warning logs are emitted ONLY in debug builds (never in release builds).
 * - User-facing messages never expose backend, database, SDK, API URLs, HTTP codes, or stack traces.
 */
object AppLogger {

    const val DEFAULT_FRIENDLY_ERROR = "Unable to complete that right now. We will keep syncing automatically."

    private val forbiddenUserPhrases = listOf(
        "tap retry",
        "please retry",
        "retry",
        "please login again",
        "login again",
        "please sign in again",
        "sign in again",
        "sign out and sign in"
    )

    private val forbiddenTechnicalTokens = listOf(
        "firebase",
        "firestore",
        "supabase",
        "postgrest",
        "postgres",
        "revenuecat",
        "purchaseserror",
        "billingclient",
        "sql",
        "select ",
        "insert ",
        "update ",
        "delete ",
        "http://",
        "https://",
        "stacktrace",
        "exception",
        "nullpointer",
        "illegalstate",
        "illegalargument",
        "jsonobject",
        "jsonarray",
        "sdk",
        "api key",
        "apikey",
        "ai studio",
        "secrets",
        "jwt",
        "rls",
        "rpc",
        "pgrst",
        "status code",
        "error code",
        "server error (",
        "default_web_client_id",
        "powered by"
    )

    fun d(tag: String, message: String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.d(tag, message) }
        }
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) {
            runCatching { if (throwable != null) Log.w(tag, message, throwable) else Log.w(tag, message) }
        }
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) {
            runCatching { if (throwable != null) Log.e(tag, message, throwable) else Log.e(tag, message) }
        }
    }

    /**
     * Always logs the real exception class, Firebase error code, details, and message to logcat
     * (never leaked to end-user UI strings) and records non-fatal errors to Crashlytics.
     */
    fun logException(tag: String, operation: String, error: Throwable?) {
        if (error == null) return
        val summary = describeException(error)
        runCatching { Log.e(tag, "[$operation] $summary", error) }
        runCatching {
            val crashlytics = com.google.firebase.crashlytics.FirebaseCrashlytics.getInstance()
            crashlytics.log("[$tag][$operation] $summary")
            crashlytics.recordException(error)
        }
    }

    fun describeException(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }.toList()
        val parts = chain.map { t ->
            when (t) {
                is com.google.firebase.functions.FirebaseFunctionsException ->
                    "FirebaseFunctionsException(code=${t.code}, details=${t.details}, message=${t.message})"
                is com.google.firebase.firestore.FirebaseFirestoreException ->
                    "FirebaseFirestoreException(code=${t.code}, message=${t.message})"
                is com.google.firebase.auth.FirebaseAuthException ->
                    "FirebaseAuthException(errorCode=${t.errorCode}, message=${t.message})"
                is com.example.firebase.LuckyBackendHttpException ->
                    "LuckyBackendHttpException(http=${t.statusCode}, message=${t.message})"
                is AppDomainException ->
                    "AppDomainException(code=${t.code}, message=${t.message})"
                else ->
                    "${t.javaClass.simpleName}(message=${t.message})"
            }
        }
        return parts.joinToString(" <- ")
    }

    /**
     * Converts any Throwable into a safe, human-friendly localized message that hides all
     * technical details and never shows forbidden "retry" or "sign in again" prompts.
     */
    fun toFriendlyUserMessage(
        error: Throwable?,
        fallback: String = DEFAULT_FRIENDLY_ERROR,
        language: com.example.ui.i18n.AppLanguage = com.example.ui.i18n.AppLanguage.EN
    ): String {
        if (error == null) return sanitizeUserMessage(fallback, DEFAULT_FRIENDLY_ERROR)
        val classified = ResilientActionExecutor.classifyError(error)
        if (classified != AppErrorCode.UNKNOWN) {
            return com.example.ui.i18n.LocalizedErrorMapper.messageFor(classified, language)
        }
        val raw = error.message?.trim().orEmpty()
        val sanitized = sanitizeUserMessage(raw, "")
        return sanitized.ifBlank {
            com.example.ui.i18n.LocalizedErrorMapper.messageFor(AppErrorCode.UNKNOWN, language)
        }
    }

    /**
     * Sanitizes an arbitrary string before showing it to an end user.
     * Never exposes "Not Found", HTTP 404, stack traces, technical SDK details,
     * or forbidden phrases like "retry", "please login again", or "sign in again".
     */
    fun sanitizeUserMessage(
        raw: String?,
        fallback: String = DEFAULT_FRIENDLY_ERROR
    ): String {
        val safeFallback = if (containsForbiddenUserPhrase(fallback)) DEFAULT_FRIENDLY_ERROR else fallback
        val msg = raw?.trim().orEmpty()
        if (msg.isBlank()) return safeFallback
        val lower = msg.lowercase()

        if (containsForbiddenUserPhrase(lower)) {
            return safeFallback
        }

        if (lower == "not found" ||
            lower == "not_found" ||
            lower.startsWith("not_found:") ||
            lower.startsWith("not found:") ||
            lower.contains("http 404") ||
            lower.contains("404 not found") ||
            lower.contains("cannot post /") ||
            lower.contains("cannot get /") ||
            lower.contains("requested entity was not found") ||
            lower.contains("function not found")
        ) {
            w("AppLogger", "Masked resource/endpoint error: $msg")
            return "Requested item or service is unavailable right now. Please check back shortly."
        }

        if (lower.contains("unable to resolve host") ||
            lower.contains("failed to connect") ||
            lower.contains("timeout") ||
            lower.contains("network is unreachable") ||
            lower.contains("no internet")
        ) {
            return "You are offline right now. Your action is saved and will sync automatically when connected."
        }

        if (forbiddenTechnicalTokens.any { lower.contains(it) }) {
            return safeFallback
        }

        if (lower.contains("expired") && lower.contains("session")) {
            return "Refreshing your connection automatically. Please wait a moment."
        }
        if (lower.contains("too many failed") || lower.contains("too many attempts")) {
            return "Too many requests right now. Please wait a short moment."
        }
        if (msg.contains('\n') && msg.contains("at com.")) {
            return safeFallback
        }
        if (msg.length > 220) {
            return safeFallback
        }
        return msg
    }

    private fun containsForbiddenUserPhrase(text: String): Boolean {
        val lower = text.lowercase()
        return forbiddenUserPhrases.any { lower.contains(it) }
    }
}
