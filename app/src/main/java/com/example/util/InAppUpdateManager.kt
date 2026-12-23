package com.example.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlayUpdateUiState(
    val isChecking: Boolean = false,
    val updateAvailableOnPlay: Boolean = false,
    val availableVersionCode: Int = 0,
    val isImmediateAllowed: Boolean = false,
    val isFlexibleAllowed: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgressPercent: Int = 0,
    val isDownloadedReadyToInstall: Boolean = false,
    val lastMessage: String? = null
)

/**
 * Google Play Policy-compliant In-App Updates controller using the official
 * `com.google.android.play:app-update-ktx` library.
 *
 * - Supports both IMMEDIATE (forced) and FLEXIBLE (background download + restart banner) flows.
 * - Resumes stalled updates on foreground resume.
 * - Falls back safely to the Google Play Store listing if Play Core is unavailable (e.g., sideloaded build).
 */
class InAppUpdateController(context: Context) {

    private val appContext = context.applicationContext
    private val appUpdateManager: AppUpdateManager by lazy { AppUpdateManagerFactory.create(appContext) }

    private val _state = MutableStateFlow(PlayUpdateUiState())
    val state: StateFlow<PlayUpdateUiState> = _state.asStateFlow()

    private var cachedUpdateInfo: AppUpdateInfo? = null
    private var listenerRegistered = false

    private val installStateListener = InstallStateUpdatedListener { installState ->
        when (installState.installStatus()) {
            InstallStatus.DOWNLOADING -> {
                val downloaded = installState.bytesDownloaded()
                val total = installState.totalBytesToDownload().coerceAtLeast(1L)
                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                _state.value = _state.value.copy(
                    isDownloading = true,
                    downloadProgressPercent = pct,
                    isDownloadedReadyToInstall = false
                )
            }
            InstallStatus.DOWNLOADED -> {
                _state.value = _state.value.copy(
                    isDownloading = false,
                    downloadProgressPercent = 100,
                    isDownloadedReadyToInstall = true,
                    lastMessage = "Update downloaded. Tap Restart to install."
                )
            }
            InstallStatus.INSTALLED -> {
                _state.value = _state.value.copy(
                    isDownloading = false,
                    isDownloadedReadyToInstall = false,
                    updateAvailableOnPlay = false
                )
            }
            InstallStatus.FAILED, InstallStatus.CANCELED -> {
                _state.value = _state.value.copy(
                    isDownloading = false,
                    lastMessage = "Update paused. You can try again anytime from Settings."
                )
            }
            else -> Unit
        }
    }

    fun registerListener() {
        if (listenerRegistered) return
        runCatching {
            appUpdateManager.registerListener(installStateListener)
            listenerRegistered = true
        }.onFailure {
            AppLogger.d(TAG, "Play update listener skipped: ${it.message}")
        }
    }

    fun unregisterListener() {
        if (!listenerRegistered) return
        runCatching {
            appUpdateManager.unregisterListener(installStateListener)
        }
        listenerRegistered = false
    }

    /**
     * Checks Google Play for updates. Also detects downloaded flexible updates waiting
     * for restart and resumes any stalled immediate update on ON_RESUME.
     */
    fun checkForPlayUpdate(
        launcher: ActivityResultLauncher<IntentSenderRequest>?,
        preferImmediate: Boolean = false,
        autoStartIfAvailable: Boolean = false,
        onCheckFinished: ((foundUpdate: Boolean, message: String) -> Unit)? = null
    ) {
        _state.value = _state.value.copy(isChecking = true)
        runCatching {
            appUpdateManager.appUpdateInfo
                .addOnSuccessListener { info ->
                    cachedUpdateInfo = info
                    val downloaded = info.installStatus() == InstallStatus.DOWNLOADED
                    val availability = info.updateAvailability()
                    val available = availability == UpdateAvailability.UPDATE_AVAILABLE
                    val inProgress = availability == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
                    val immediateOk = info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE)
                    val flexibleOk = info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)

                    _state.value = _state.value.copy(
                        isChecking = false,
                        updateAvailableOnPlay = available || inProgress,
                        availableVersionCode = info.availableVersionCode(),
                        isImmediateAllowed = immediateOk,
                        isFlexibleAllowed = flexibleOk,
                        isDownloadedReadyToInstall = downloaded
                    )

                    if (inProgress && launcher != null && immediateOk) {
                        launchFlowInternal(info, AppUpdateType.IMMEDIATE, launcher)
                        onCheckFinished?.invoke(true, "Resuming update...")
                        return@addOnSuccessListener
                    }

                    if (available && autoStartIfAvailable && launcher != null) {
                        val chosenType = when {
                            preferImmediate && immediateOk -> AppUpdateType.IMMEDIATE
                            flexibleOk -> AppUpdateType.FLEXIBLE
                            immediateOk -> AppUpdateType.IMMEDIATE
                            else -> null
                        }
                        if (chosenType != null) {
                            launchFlowInternal(info, chosenType, launcher)
                        }
                    }

                    val msg = when {
                        downloaded -> "Update is downloaded and ready to install."
                        available -> "A new version of LAC is available on Google Play."
                        else -> "LAC is up to date."
                    }
                    onCheckFinished?.invoke(available || downloaded, msg)
                }
                .addOnFailureListener { e ->
                    AppLogger.d(TAG, "Play Store update check unavailable (likely non-Play install): ${e.message}")
                    _state.value = _state.value.copy(isChecking = false)
                    onCheckFinished?.invoke(false, "You're on the latest installed build.")
                }
        }.onFailure { e ->
            AppLogger.d(TAG, "Play update check skipped safely: ${e.message}")
            _state.value = _state.value.copy(isChecking = false)
            onCheckFinished?.invoke(false, "You're on the latest installed build.")
        }
    }

    /**
     * Triggers Google Play's native in-app update dialog if Play has an update cached,
     * otherwise opens the Google Play Store listing as a clean fallback.
     */
    fun triggerUpdate(
        launcher: ActivityResultLauncher<IntentSenderRequest>?,
        immediate: Boolean,
        fallbackPlayStoreUrl: String = ""
    ) {
        val info = cachedUpdateInfo
        val desiredType = if (immediate) AppUpdateType.IMMEDIATE else AppUpdateType.FLEXIBLE
        if (info != null &&
            launcher != null &&
            (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE ||
                info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS)
        ) {
            val typeToUse = when {
                info.isUpdateTypeAllowed(desiredType) -> desiredType
                info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE) -> AppUpdateType.IMMEDIATE
                info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) -> AppUpdateType.FLEXIBLE
                else -> null
            }
            if (typeToUse != null && launchFlowInternal(info, typeToUse, launcher)) {
                return
            }
        }
        openPlayStoreForUpdate(appContext, fallbackPlayStoreUrl)
    }

    private fun launchFlowInternal(
        info: AppUpdateInfo,
        @AppUpdateType updateType: Int,
        launcher: ActivityResultLauncher<IntentSenderRequest>
    ): Boolean {
        return runCatching {
            val options = AppUpdateOptions.newBuilder(updateType).build()
            appUpdateManager.startUpdateFlowForResult(info, launcher, options)
        }.onFailure {
            AppLogger.w(TAG, "Failed to start Play in-app update flow: ${it.message}")
        }.getOrDefault(false)
    }

    fun completeFlexibleUpdate() {
        runCatching {
            appUpdateManager.completeUpdate()
        }.onFailure {
            AppLogger.w(TAG, "completeUpdate failed: ${it.message}")
        }
    }

    companion object {
        private const val TAG = "InAppUpdateController"

        fun openPlayStoreForUpdate(context: Context, customPlayUrl: String = "") {
            val trimmed = customPlayUrl.trim()
            if (trimmed.startsWith("https://play.google.com/", ignoreCase = true) ||
                trimmed.startsWith("market://", ignoreCase = true)
            ) {
                val customIntent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(customIntent) }.isSuccess) return
            }
            InAppReviewManager.openPlayStoreListing(context)
        }
    }
}
