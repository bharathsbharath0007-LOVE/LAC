package com.example.data

import androidx.annotation.Keep

/**
 * Live remote configuration stored in Cloud Firestore (`app_remote_config/live`).
 * Lets the admin toggle announcements, maintenance mode, feature flags, and
 * Play Store update requirements instantly without releasing a new APK.
 */
@Keep
data class AppRemoteConfig(
    val id: String = "default",
    val latestVersionCode: Int = 1,
    val latestVersionName: String = "1.0",
    val minSupportedVersionCode: Int = 1,
    val forceUpdate: Boolean = false,
    val updateTitle: String = "New LAC update available",
    val updateNotes: String = "Bug fixes, speed improvements, and new features.",
    val maintenanceMode: Boolean = false,
    val maintenanceMessage: String = "LAC is undergoing quick maintenance. Please check back shortly.",
    val announcementBanner: String = "",
    val announcementActive: Boolean = false,
    val enableProblemPosting: Boolean = true,
    val enableLuckyAi: Boolean = true,
    val playStoreUrl: String = "",
    val updatedBy: String = "",
    val updatedAt: Timestamp? = null
)

enum class AppUpdateDecision {
    UP_TO_DATE,
    OPTIONAL_UPDATE,
    FORCE_UPDATE,
    MAINTENANCE
}

/**
 * Pure, deterministic evaluator combining the installed BuildConfig.VERSION_CODE
 * with the live Supabase AppRemoteConfig.
 */
object AppUpdatePolicy {

    fun evaluate(
        currentVersionCode: Int,
        config: AppRemoteConfig
    ): AppUpdateDecision {
        if (config.maintenanceMode) {
            return AppUpdateDecision.MAINTENANCE
        }
        if (currentVersionCode < config.minSupportedVersionCode) {
            return AppUpdateDecision.FORCE_UPDATE
        }
        if (config.forceUpdate && currentVersionCode < config.latestVersionCode) {
            return AppUpdateDecision.FORCE_UPDATE
        }
        if (currentVersionCode < config.latestVersionCode) {
            return AppUpdateDecision.OPTIONAL_UPDATE
        }
        return AppUpdateDecision.UP_TO_DATE
    }
}
