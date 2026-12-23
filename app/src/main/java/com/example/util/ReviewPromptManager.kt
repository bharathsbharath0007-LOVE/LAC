package com.example.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * Pure, deterministic state machine for the 2-minute active-use In-App Review trigger:
 * - Counts 2 minutes (120,000 ms) of active foreground use.
 * - Pauses the timer whenever the app goes to the background.
 * - Triggers ONLY at a natural pause (never while user is speaking/listening or Lucky is speaking/thinking).
 * - Never asks repeatedly (fires at most once).
 * - Launches Google Play In-App Review directly with NO popup or pre-rating question before it.
 */
class ActiveUsageReviewTracker(
    initialAccumulatedActiveMs: Long = 0L,
    initialHasRequested: Boolean = false
) {
    var accumulatedActiveMs: Long = initialAccumulatedActiveMs.coerceAtLeast(0L)
        private set

    var hasRequestedReview: Boolean = initialHasRequested
        private set

    var isInForeground: Boolean = false
        private set

    private var foregroundStartMs: Long = 0L

    fun onForegroundResumed(nowMs: Long) {
        if (isInForeground) return
        isInForeground = true
        foregroundStartMs = nowMs
    }

    fun onBackgroundPaused(nowMs: Long): Long {
        if (!isInForeground) return accumulatedActiveMs
        val delta = (nowMs - foregroundStartMs).coerceAtLeast(0L)
        accumulatedActiveMs += delta
        isInForeground = false
        foregroundStartMs = 0L
        return accumulatedActiveMs
    }

    fun totalActiveMs(nowMs: Long): Long {
        if (!isInForeground) return accumulatedActiveMs
        val delta = (nowMs - foregroundStartMs).coerceAtLeast(0L)
        return accumulatedActiveMs + delta
    }

    fun remainingActiveMs(nowMs: Long): Long {
        if (hasRequestedReview) return -1L
        return (REQUIRED_ACTIVE_MS - totalActiveMs(nowMs)).coerceAtLeast(0L)
    }

    /**
     * Returns true ONLY when:
     * 1. We have not already requested an in-app review before
     * 2. The app is actively in the foreground
     * 3. Total active foreground usage has reached >= 2 minutes (120,000 ms)
     * 4. Neither the user nor Lucky is currently speaking, listening, or thinking (natural pause)
     */
    fun shouldTriggerReviewNow(
        nowMs: Long,
        isUserSpeaking: Boolean,
        isLuckySpeaking: Boolean,
        isLuckyThinking: Boolean = false
    ): Boolean {
        if (hasRequestedReview) return false
        if (!isInForeground) return false
        if (isUserSpeaking || isLuckySpeaking || isLuckyThinking) return false
        return totalActiveMs(nowMs) >= REQUIRED_ACTIVE_MS
    }

    fun markReviewRequested(nowMs: Long) {
        if (isInForeground) {
            val delta = (nowMs - foregroundStartMs).coerceAtLeast(0L)
            accumulatedActiveMs += delta
            foregroundStartMs = nowMs
        }
        hasRequestedReview = true
    }

    companion object {
        const val REQUIRED_ACTIVE_MS: Long = 2L * 60L * 1000L // 2 minutes active foreground use
    }
}

/**
 * Android lifecycle-friendly wrapper around Google Play In-App Review API + Play Store page launcher.
 * - Zero pre-rating popup or question
 * - Never asks for 5 stars or offers rewards
 * - Continues silently if Play suppresses the card or device lacks Play Store
 */
class InAppReviewManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val tracker = ActiveUsageReviewTracker(
        initialAccumulatedActiveMs = prefs.getLong(KEY_ACCUMULATED_ACTIVE_MS, 0L),
        initialHasRequested = prefs.getBoolean(KEY_HAS_REQUESTED_REVIEW, false)
    )

    fun onForegroundResumed(nowMs: Long = System.currentTimeMillis()) {
        tracker.onForegroundResumed(nowMs)
    }

    fun onBackgroundPaused(nowMs: Long = System.currentTimeMillis()) {
        val total = tracker.onBackgroundPaused(nowMs)
        prefs.edit().putLong(KEY_ACCUMULATED_ACTIVE_MS, total).apply()
    }

    fun launchInAppReviewIfReady(
        context: Context,
        isUserSpeaking: Boolean,
        isLuckySpeaking: Boolean,
        isLuckyThinking: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!tracker.shouldTriggerReviewNow(nowMs, isUserSpeaking, isLuckySpeaking, isLuckyThinking)) {
            return false
        }
        val activity = context.findActivity() ?: return false

        // Mark requested immediately so we never ask repeatedly, even if Play chooses not to render the card
        tracker.markReviewRequested(nowMs)
        prefs.edit()
            .putBoolean(KEY_HAS_REQUESTED_REVIEW, true)
            .putLong(KEY_ACCUMULATED_ACTIVE_MS, tracker.accumulatedActiveMs)
            .apply()

        runCatching {
            val reviewManager = ReviewManagerFactory.create(appContext)
            reviewManager.requestReviewFlow().addOnCompleteListener { requestTask ->
                if (requestTask.isSuccessful) {
                    val reviewInfo = requestTask.result
                    runCatching {
                        reviewManager.launchReviewFlow(activity, reviewInfo)
                            .addOnCompleteListener {
                                // Continue normally regardless of whether the user reviewed or Play suppressed the dialog
                                AppLogger.d(TAG, "Google Play In-App Review flow finished.")
                            }
                    }
                } else {
                    AppLogger.d(TAG, "In-App Review flow unavailable; continuing normally.")
                }
            }
        }.onFailure {
            AppLogger.d(TAG, "In-App Review skipped safely: ${it.message}")
        }
        return true
    }

    companion object {
        private const val TAG = "InAppReviewManager"
        private const val PREFS_NAME = "lucky_in_app_review_prefs"
        private const val KEY_ACCUMULATED_ACTIVE_MS = "accumulated_active_ms"
        private const val KEY_HAS_REQUESTED_REVIEW = "has_requested_review"

        /**
         * Opens the app's Google Play Store listing for the "Rate Lucky" button in Settings.
         */
        fun openPlayStoreListing(context: Context) {
            val pkg = context.packageName
            val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$pkg")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(marketIntent) }
                .onFailure { runCatching { context.startActivity(webIntent) } }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
