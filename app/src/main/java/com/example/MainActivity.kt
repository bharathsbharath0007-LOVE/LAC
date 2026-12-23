package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.signOutUser
import com.example.data.*
import com.example.firebase.FirebaseNotificationsRepository
import com.example.firebase.FirebaseUserProfileRepository
import com.example.notifications.MitrFirebaseMessagingService
import com.example.ui.components.BharatTopHeader
import com.example.ui.components.FlexibleUpdateReadyBanner
import com.example.ui.components.ForceUpdateBlockingScreen
import com.example.ui.components.HireChatSheet
import com.example.ui.components.LiveAnnouncementBanner
import com.example.ui.components.LuckyController
import com.example.ui.components.MaintenanceBlockingScreen
import com.example.ui.components.OptionalUpdateBanner
import com.example.ui.components.OfflineStatusBanner
import com.example.ui.components.WithLuckyAssistantOverlay
import com.example.ui.components.rememberLuckyController
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.i18n.LocaleFormatters
import com.example.ui.i18n.stringsFor
import com.example.ui.screens.*
import com.example.ui.theme.*
import com.example.util.AppLogger
import com.example.util.AppThemeMode
import com.example.util.InAppReviewManager
import com.example.util.InAppUpdateController
import com.example.util.LuckyPreferences
import com.example.util.LuckyUiSettings
import com.example.util.LuckyVoiceEngine
import com.example.util.NetworkMonitor
import com.example.util.PlayUpdateUiState
import com.example.viewmodel.BharatViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import com.razorpay.PaymentData
import com.razorpay.PaymentResultWithDataListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "AppCheckInit"

// App Check contract keys. These strings are defined by the Firebase SDK and
// the runtime harness, so do not rename them.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        // 1. Ensure FirebaseApp is initialized
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        if (BuildConfig.DEBUG) {
            // 2. Debug: Read debug token from Intent extra
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)

            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // CRITICAL: MUST use commit() instead of apply() so the secret is written
                // synchronously before DebugAppCheckProviderFactory reads it.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                android.util.Log.d(TAG, "App Check debug secret configured successfully.")
            } else {
                android.util.Log.w(TAG, "No debug token found in Intent extra.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            android.util.Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            // 3. Release: Look up recaptcha_site_key safely without throwing Resources.NotFoundException
            val resId = context.resources.getIdentifier(
                RECAPTCHA_SITE_KEY_RES,
                "string",
                context.packageName
            )
            if (resId != 0) {
                val siteKey = context.getString(resId)
                if (siteKey.isNotBlank()) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    android.util.Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                } else {
                    android.util.Log.e(TAG, "recaptcha_site_key resource string is blank.")
                }
            } else {
                android.util.Log.e(TAG, "recaptcha_site_key string resource not found in package.")
            }
        }
    } catch (e: Exception) {
        // Log explicitly to keep App Check attestation failures visible
        android.util.Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

enum class MainTab {
    HOME, PROBLEMS, ATTENDANCE, CALCULATOR, DIRECTORY_OR_PROFILE, SETTINGS
}

class MainActivity : ComponentActivity(), PaymentResultWithDataListener {

    private var razorpayResultListener: ((
        success: Boolean,
        orderId: String?,
        paymentIdOrCode: String?,
        signature: String?,
        detailMessage: String?
    ) -> Unit)? = null

    fun setRazorpayResultListener(
        listener: ((
            success: Boolean,
            orderId: String?,
            paymentIdOrCode: String?,
            signature: String?,
            detailMessage: String?
        ) -> Unit)?
    ) {
        razorpayResultListener = listener
    }

    override fun onPaymentSuccess(razorpayPaymentID: String?, paymentData: PaymentData?) {
        razorpayResultListener?.invoke(
            true,
            paymentData?.orderId,
            paymentData?.paymentId ?: razorpayPaymentID,
            paymentData?.signature,
            null
        )
    }

    override fun onPaymentError(code: Int, response: String?, paymentData: PaymentData?) {
        razorpayResultListener?.invoke(
            false,
            paymentData?.orderId,
            code.toString(),
            paymentData?.signature,
            response
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Load saved theme synchronously BEFORE first frame so dark-mode users never see a white flash.
        val initialThemeMode = LuckyPreferences.readSavedThemeModeSync(applicationContext)
        val initialDark = initialThemeMode.isDark
        window?.setBackgroundDrawable(
            ColorDrawable(if (initialDark) 0xFF110E1A.toInt() else 0xFFF6F4FA.toInt())
        )
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check synchronously with launch intent BEFORE any UI, ViewModels, or Firebase operations.
        configureAppCheck(this, intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = if (initialDark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            }
        )
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.P..Build.VERSION_CODES.Q) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val luckyPrefs = LuckyPreferences(applicationContext)
        setContent {
            val uiSettings by luckyPrefs.settings.collectAsStateWithLifecycle()
            // Strictly Light by default for every new user even if phone is in dark mode.
            val useDarkTheme = uiSettings.themeMode.isDark
            var appliedDarkTheme by remember { mutableStateOf(initialDark) }
            LaunchedEffect(useDarkTheme) {
                if (appliedDarkTheme != useDarkTheme) {
                    appliedDarkTheme = useDarkTheme
                    window.setBackgroundDrawable(
                        ColorDrawable(if (useDarkTheme) 0xFF110E1A.toInt() else 0xFFF6F4FA.toInt())
                    )
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = false
                    controller.isAppearanceLightNavigationBars = !useDarkTheme
                }
            }
            BharatKaSathiTheme(
                darkTheme = useDarkTheme,
                reduceMotionOverride = uiSettings.reduceMotionOverride
            ) {
                BharatKaSathiRoot(
                    luckyPrefs = luckyPrefs,
                    uiSettings = uiSettings
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!intent.getStringExtra(DEBUG_TOKEN_EXTRA).isNullOrEmpty()) {
            configureAppCheck(this, intent)
        }
    }
}

@Composable
private fun BharatKaSathiRoot(
    luckyPrefs: LuckyPreferences,
    uiSettings: LuckyUiSettings
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val sharedVoiceEngine = remember(context) { LuckyVoiceEngine(context) }
    val luckyController = rememberLuckyController()
    val reviewManager = remember(context) { InAppReviewManager(context) }
    val updateController = remember(context) { InAppUpdateController(context) }
    val networkMonitor = remember(context) { NetworkMonitor(context) }
    val syncState by networkMonitor.syncState.collectAsStateWithLifecycle()
    val isOnline = syncState.isOnline

    // Defer NetworkMonitor & TTS warmup until after the first frame so VRI SurfaceSyncGroup never stalls
    LaunchedEffect(networkMonitor, sharedVoiceEngine) {
        withFrameNanos { }
        withContext(Dispatchers.IO) {
            networkMonitor.start()
        }
        delay(600L)
        sharedVoiceEngine.warmupTtsAsync()
    }
    DisposableEffect(networkMonitor) {
        BharatRepository.snapshotMetadataListener = { fromCache, hasPending ->
            networkMonitor.updateFirestoreMetadata(fromCache, hasPending)
        }
        onDispose {
            BharatRepository.snapshotMetadataListener = null
            networkMonitor.stop()
        }
    }
    val playUpdateState by updateController.state.collectAsStateWithLifecycle()
    val playUpdateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            AppLogger.d("InAppUpdate", "Play update flow dismissed or cancelled (code=${result.resultCode})")
        }
    }
    var preAuthRemoteConfig by remember { mutableStateOf(AppRemoteConfig()) }
    var refreshPreAuthConfigNonce by remember { mutableIntStateOf(0) }
    var firebaseReady by remember { mutableStateOf(false) }

    DisposableEffect(sharedVoiceEngine) {
        onDispose { sharedVoiceEngine.shutdown() }
    }

    // Defer Play In-App Updates registration until after the initial frame settles
    LaunchedEffect(updateController) {
        withFrameNanos { }
        delay(500L)
        withContext(Dispatchers.IO) {
            updateController.registerListener()
        }
        updateController.checkForPlayUpdate(
            launcher = playUpdateLauncher,
            preferImmediate = false,
            autoStartIfAvailable = false
        )
    }

    // Track 2 minutes of active foreground use + check/resume Play In-App Updates on subsequent foreground resumes
    DisposableEffect(lifecycleOwner, reviewManager, updateController) {
        var firstResumeSkipped = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    reviewManager.onForegroundResumed()
                    if (firstResumeSkipped) {
                        updateController.checkForPlayUpdate(
                            launcher = playUpdateLauncher,
                            preferImmediate = false,
                            autoStartIfAvailable = false
                        )
                    } else {
                        firstResumeSkipped = true
                    }
                }
                Lifecycle.Event.ON_PAUSE -> reviewManager.onBackgroundPaused()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            reviewManager.onForegroundResumed()
        }
        onDispose {
            reviewManager.onBackgroundPaused()
            updateController.unregisterListener()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // At the next natural pause after 2 minutes of active use (never while user or Lucky is speaking/thinking),
    // launch Google Play In-App Review directly with zero pre-popup.
    LaunchedEffect(
        reviewManager,
        luckyController.isListening,
        luckyController.isSpeaking,
        luckyController.isThinking
    ) {
        while (!reviewManager.tracker.hasRequestedReview) {
            val triggered = reviewManager.launchInAppReviewIfReady(
                context = context,
                isUserSpeaking = luckyController.isListening,
                isLuckySpeaking = luckyController.isSpeaking,
                isLuckyThinking = luckyController.isThinking
            )
            if (triggered) break
            val remaining = reviewManager.tracker.remainingActiveMs(System.currentTimeMillis())
            if (remaining < 0L) break
            val waitMs = if (remaining == 0L) 1_500L else remaining.coerceAtMost(5_000L)
            delay(waitMs)
        }
    }

    var authReady by remember { mutableStateOf(false) }
    var preAuthLanguage by remember {
        mutableStateOf(
            AppLanguage.fromCode(LuckyPreferences.readSavedLanguageCodeSync(context.applicationContext))
        )
    }
    var preAuthRole by rememberSaveable { mutableStateOf<UserRole?>(null) }

    var silentSignInAttempted by remember { mutableStateOf(false) }

    LaunchedEffect(refreshPreAuthConfigNonce) {
        // Yield at least one full frame so VRI[MainActivity] completes its SurfaceSyncGroup immediately
        withFrameNanos { }
        withContext(Dispatchers.IO) {
            com.example.firebase.MitrFirebase.initializeSecondaryServices(context.applicationContext)
            com.example.util.MitrAnalytics.initialize(context.applicationContext)
        }
        firebaseReady = true
        withContext(Dispatchers.IO) {
            preAuthRemoteConfig = kotlinx.coroutines.withTimeoutOrNull(3_000L) {
                runCatching {
                    BharatRepository.fetchPublicAppRemoteConfig(context.applicationContext)
                }.getOrDefault(AppRemoteConfig())
            } ?: AppRemoteConfig()
        }
        if (!silentSignInAttempted && com.example.auth.AuthSessionRepository.currentUser == null) {
            silentSignInAttempted = true
            kotlinx.coroutines.withTimeoutOrNull(2_500L) {
                runCatching {
                    val cm = CredentialManager.create(context)
                    com.example.auth.FirebaseAuthManager.attemptSilentGoogleSignIn(context, cm)
                }
            }
        }
        authReady = true
    }

    if (!firebaseReady) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "LAC",
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary
                )
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
        return
    }

    val currentFirebaseUser by remember { com.example.auth.AuthSessionRepository.observeAuthState() }
        .collectAsStateWithLifecycle(initialValue = com.example.auth.AuthSessionRepository.currentUser)

    LaunchedEffect(currentFirebaseUser?.uid) {
        withContext(Dispatchers.IO) {
            com.example.util.MitrAnalytics.setAnonymizedUserId(currentFirebaseUser?.uid)
        }
    }

    if (!authReady) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "LAC",
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary
                )
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
        return
    }

    val activeFirebaseUser = currentFirebaseUser
    if (activeFirebaseUser == null) {
        val preAuthDecision = remember(preAuthRemoteConfig) {
            AppUpdatePolicy.evaluate(
                currentVersionCode = BuildConfig.VERSION_CODE,
                config = preAuthRemoteConfig
            )
        }
        if (preAuthDecision == AppUpdateDecision.MAINTENANCE) {
            MaintenanceBlockingScreen(
                message = preAuthRemoteConfig.maintenanceMessage,
                onRefresh = { refreshPreAuthConfigNonce++ }
            )
            return
        }
        if (preAuthDecision == AppUpdateDecision.FORCE_UPDATE) {
            ForceUpdateBlockingScreen(
                config = preAuthRemoteConfig,
                currentVersionName = BuildConfig.VERSION_NAME,
                onUpdateNow = {
                    updateController.triggerUpdate(
                        launcher = playUpdateLauncher,
                        immediate = true,
                        fallbackPlayStoreUrl = preAuthRemoteConfig.playStoreUrl
                    )
                }
            )
            return
        }

        val preAuthAi = remember { AiHelpRepository() }
        BharatKaSathiTheme(
            darkTheme = uiSettings.themeMode.isDark,
            reduceMotionOverride = uiSettings.reduceMotionOverride,
            language = preAuthLanguage
        ) {
            CompositionLocalProvider(
                LocalStrings provides stringsFor(preAuthLanguage),
                LocalAppLanguage provides preAuthLanguage
            ) {
                WithLuckyAssistantOverlay(
                    isSignedIn = false,
                    language = preAuthLanguage,
                    userRole = preAuthRole ?: UserRole.GUEST,
                    currentScreen = "Sign In",
                    sharedVoiceEngine = sharedVoiceEngine,
                    controller = luckyController,
                    onAskLucky = { q, summary ->
                        preAuthAi.askLucky(q, preAuthLanguage.code, preAuthRole?.name ?: "GUEST", summary, isSignedIn = false, currentScreen = "Sign In")
                    },
                    onStreamLucky = { q, hist, summary, onDelta ->
                        preAuthAi.streamLucky(
                            question = q,
                            languageCode = preAuthLanguage.code,
                            userRole = preAuthRole?.name ?: "GUEST",
                            availableWorkersSummary = summary,
                            history = hist,
                            isSignedIn = false,
                            currentScreen = "Sign In",
                            onDelta = onDelta
                        )
                    },
                    onChangeLanguage = { lang ->
                        preAuthLanguage = lang
                        luckyPrefs.setLanguageCode(lang.code)
                    }
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        OfflineStatusBanner(
                            isOnline = syncState.isOnline,
                            isFromCache = syncState.isFromCache,
                            hasPendingWrites = syncState.hasPendingWrites,
                            onRetry = {
                                networkMonitor.refresh()
                                refreshPreAuthConfigNonce++
                            },
                            modifier = Modifier.statusBarsPadding()
                        )
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            AuthScreen(
                                selectedLanguage = preAuthLanguage,
                                onLanguageChange = { lang ->
                                    preAuthLanguage = lang
                                    luckyPrefs.setLanguageCode(lang.code)
                                },
                                onAuthSuccess = {
                                    // FirebaseAuth.AuthStateListener updates currentFirebaseUser automatically
                                },
                                selectedPreAuthRole = preAuthRole,
                                onSelectPreAuthRole = { preAuthRole = it }
                            )
                        }
                    }
                }
            }
        }
    } else {
        val uid = activeFirebaseUser.uid
        val defaultName = activeFirebaseUser.displayName?.takeIf { it.isNotBlank() }
            ?: activeFirebaseUser.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "LAC User"
        key(uid) {
            AuthenticatedAppLoader(
                currentUserId = uid,
                defaultDisplayName = defaultName,
                initialLanguage = preAuthLanguage,
                initialRole = preAuthRole,
                isOnline = isOnline,
                onRetryConnectivity = { networkMonitor.refresh() },
                onAccountDeletedReset = {
                    preAuthRole = null
                    preAuthLanguage = AppLanguage.EN
                    luckyPrefs.clearAll()
                },
                luckyPrefs = luckyPrefs,
                uiSettings = uiSettings,
                sharedVoiceEngine = sharedVoiceEngine,
                luckyController = luckyController,
                updateController = updateController,
                playUpdateState = playUpdateState,
                onTriggerPlayUpdate = { immediate, playUrl ->
                    updateController.triggerUpdate(
                        launcher = playUpdateLauncher,
                        immediate = immediate,
                        fallbackPlayStoreUrl = playUrl
                    )
                },
                onManualCheckForUpdate = { onResult ->
                    refreshPreAuthConfigNonce++
                    updateController.checkForPlayUpdate(
                        launcher = playUpdateLauncher,
                        preferImmediate = false,
                        autoStartIfAvailable = true,
                        onCheckFinished = onResult
                    )
                }
            )
        }
    }
}

@Composable
private fun AuthenticatedAppLoader(
    currentUserId: String,
    defaultDisplayName: String,
    initialLanguage: AppLanguage,
    initialRole: UserRole?,
    isOnline: Boolean,
    onRetryConnectivity: () -> Unit,
    onAccountDeletedReset: () -> Unit,
    luckyPrefs: LuckyPreferences,
    uiSettings: LuckyUiSettings,
    sharedVoiceEngine: LuckyVoiceEngine,
    luckyController: LuckyController,
    updateController: InAppUpdateController,
    playUpdateState: PlayUpdateUiState,
    onTriggerPlayUpdate: (immediate: Boolean, playUrl: String) -> Unit,
    onManualCheckForUpdate: (onResult: (Boolean, String) -> Unit) -> Unit
) {
    val appContext = LocalContext.current.applicationContext
    val repo by produceState<BharatRepository?>(initialValue = null, key1 = currentUserId) {
        value = withContext(Dispatchers.IO) { BharatRepository(appContext) }
    }
    val activeRepo = repo
    if (activeRepo == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "LAC",
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary
                )
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
        return
    }
    AuthenticatedApp(
        currentUserId = currentUserId,
        defaultDisplayName = defaultDisplayName,
        initialLanguage = initialLanguage,
        initialRole = initialRole,
        isOnline = isOnline,
        onRetryConnectivity = onRetryConnectivity,
        onAccountDeletedReset = onAccountDeletedReset,
        repo = activeRepo,
        luckyPrefs = luckyPrefs,
        uiSettings = uiSettings,
        sharedVoiceEngine = sharedVoiceEngine,
        luckyController = luckyController,
        updateController = updateController,
        playUpdateState = playUpdateState,
        onTriggerPlayUpdate = onTriggerPlayUpdate,
        onManualCheckForUpdate = onManualCheckForUpdate
    )
}

@Composable
private fun AuthenticatedApp(
    currentUserId: String,
    defaultDisplayName: String,
    initialLanguage: AppLanguage,
    initialRole: UserRole?,
    isOnline: Boolean,
    onRetryConnectivity: () -> Unit,
    onAccountDeletedReset: () -> Unit,
    repo: BharatRepository,
    luckyPrefs: LuckyPreferences,
    uiSettings: LuckyUiSettings,
    sharedVoiceEngine: LuckyVoiceEngine,
    luckyController: LuckyController,
    updateController: InAppUpdateController,
    playUpdateState: PlayUpdateUiState,
    onTriggerPlayUpdate: (immediate: Boolean, playUrl: String) -> Unit,
    onManualCheckForUpdate: (onResult: (Boolean, String) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager by remember(context) { lazy { CredentialManager.create(context) } }
    val firebaseNotifRepo = remember(context) { FirebaseNotificationsRepository(context.applicationContext) }
    val firebaseProfileRepo = remember(context) { FirebaseUserProfileRepository(context.applicationContext) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && currentUserId.isNotBlank()) {
            scope.launch {
                MitrFirebaseMessagingService.syncCurrentFcmToken(context.applicationContext, currentUserId)
            }
        }
    }

    val vm: BharatViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                BharatViewModel(
                    currentUserId = currentUserId,
                    defaultDisplayName = defaultDisplayName,
                    repo = repo,
                    firebaseNotifRepo = firebaseNotifRepo,
                    firebaseProfileRepo = firebaseProfileRepo,
                    appContext = context.applicationContext,
                    initialRole = initialRole
                )
            }
        }
    )

    val accountState by vm.userAccountState.collectAsStateWithLifecycle()
    val accountLoaded = (accountState as? UiState.Success)?.data
    LaunchedEffect(accountLoaded?.id, accountLoaded?.profileCompleted, initialLanguage) {
        if (accountLoaded != null && !accountLoaded.profileCompleted && initialLanguage != AppLanguage.EN) {
            vm.setLanguage(initialLanguage)
        }
    }

    val language by vm.language.collectAsStateWithLifecycle()
    val allWorkers by vm.allDirectoryWorkers.collectAsStateWithLifecycle()
    val myOwnLabourProfile by vm.myOwnLabourProfile.collectAsStateWithLifecycle()
    val approvedPaymentMap by vm.allAccessiblePaymentMap.collectAsStateWithLifecycle()
    val revealedWorkerPhones by vm.revealedWorkerPhones.collectAsStateWithLifecycle()
    val revealingLabourId by vm.revealingLabourId.collectAsStateWithLifecycle()
    val ownPaymentMap by vm.ownPaymentDetailsMap.collectAsStateWithLifecycle()
    val contactRequests by vm.contactRequests.collectAsStateWithLifecycle()
    val attendanceSheets by vm.attendanceSheets.collectAsStateWithLifecycle()
    val attendanceEditLogs by vm.attendanceEditLogs.collectAsStateWithLifecycle()
    val lastAttendanceUndo by vm.lastAttendanceUndo.collectAsStateWithLifecycle()
    val workerRatings by vm.workerRatings.collectAsStateWithLifecycle()
    val findLabourFilters by vm.findLabourFilters.collectAsStateWithLifecycle()
    val salaryRecords by vm.salaryRecords.collectAsStateWithLifecycle()
    val hireRequests by vm.hireRequests.collectAsStateWithLifecycle()
    val activeHireChatId by vm.activeHireChatId.collectAsStateWithLifecycle()
    val activeHireMessages by vm.activeHireMessages.collectAsStateWithLifecycle()
    val hireChatLoading by vm.hireChatLoading.collectAsStateWithLifecycle()
    val hireChatError by vm.hireChatError.collectAsStateWithLifecycle()
    val acceptedOfferAddresses by vm.acceptedOfferAddresses.collectAsStateWithLifecycle()
    val problemPosts by vm.problemPosts.collectAsStateWithLifecycle()
    val solveRequests by vm.solveRequests.collectAsStateWithLifecycle()
    val mediaUploadProgress by vm.mediaUploadProgress.collectAsStateWithLifecycle()
    val isUploadingProblem by vm.isUploadingProblem.collectAsStateWithLifecycle()
    val selectedMonth by vm.selectedMonth.collectAsStateWithLifecycle()
    val selectedDay by vm.selectedDay.collectAsStateWithLifecycle()
    val notificationCount by vm.notificationCount.collectAsStateWithLifecycle()
    val homePriorityCards by vm.homePriorityCards.collectAsStateWithLifecycle()
    val routedNotifications by vm.routedNotifications.collectAsStateWithLifecycle()
    val notificationPreferences by vm.notificationPreferences.collectAsStateWithLifecycle()
    val isBusy by vm.isBusy.collectAsStateWithLifecycle()
    val isSavingProfile by vm.isSavingProfile.collectAsStateWithLifecycle()
    val lastSavedLabourProfile by vm.lastSavedLabourProfile.collectAsStateWithLifecycle()
    val labourProfileSaveError by vm.labourProfileSaveError.collectAsStateWithLifecycle()
    val workspaceInitError by vm.workspaceInitError.collectAsStateWithLifecycle()
    val snackbarMessage by vm.snackbar.collectAsStateWithLifecycle()
    val appRemoteConfig by vm.appRemoteConfig.collectAsStateWithLifecycle()
    val managedProfiles by vm.managedProfiles.collectAsStateWithLifecycle()
    val managedProfilesLoading by vm.managedProfilesLoading.collectAsStateWithLifecycle()
    val managedProfilesHasMore by vm.managedProfilesHasMore.collectAsStateWithLifecycle()
    val managedProfilesError by vm.managedProfilesError.collectAsStateWithLifecycle()
    val managedHireRequests by vm.managedHireRequests.collectAsStateWithLifecycle()
    val revealedManagedContacts by vm.revealedManagedContacts.collectAsStateWithLifecycle()
    val claimableManagedProfileId by vm.claimableManagedProfileId.collectAsStateWithLifecycle()
    val inFlightHireWorkerIds by vm.inFlightHireWorkerIds.collectAsStateWithLifecycle()
    val inFlightHireResponseIds by vm.inFlightHireResponseIds.collectAsStateWithLifecycle()
    val pendingOfflineActionsCount by vm.pendingOfflineActionsCount.collectAsStateWithLifecycle()
    val activeWagePayment by vm.activeWagePayment.collectAsStateWithLifecycle()
    val isStartingWagePayment by vm.isStartingWagePayment.collectAsStateWithLifecycle()
    val isRefreshingWagePayment by vm.isRefreshingWagePayment.collectAsStateWithLifecycle()
    val wagePaymentStep by vm.wagePaymentStep.collectAsStateWithLifecycle()
    val wagePaymentMessage by vm.wagePaymentMessage.collectAsStateWithLifecycle()

    val hostMainActivity = context as? MainActivity
    DisposableEffect(hostMainActivity, vm) {
        val listener: (Boolean, String?, String?, String?, String?) -> Unit = { success, orderId, idOrCode, sig, detail ->
            vm.onRazorpaySdkResult(
                success = success,
                orderId = orderId,
                paymentIdOrCode = idOrCode,
                signature = sig,
                detailMessage = detail
            )
        }
        hostMainActivity?.setRazorpayResultListener(listener)
        onDispose {
            hostMainActivity?.setRazorpayResultListener(null)
        }
    }

    // Automatically flush queued offline actions and reconnect listeners whenever network returns
    LaunchedEffect(isOnline) {
        if (isOnline) {
            vm.onNetworkRestored()
        }
    }

    var dismissedAnnouncement by rememberSaveable { mutableStateOf("") }
    var dismissedOptionalUpdateCode by rememberSaveable { mutableIntStateOf(0) }
    var showManagedLabourForm by remember { mutableStateOf(false) }
    var editingManagedProfile by remember { mutableStateOf<ManagedLabourProfile?>(null) }
    var contractorDirectorySubTab by rememberSaveable { mutableIntStateOf(0) }

    // Sync user's saved theme preference from server profile once on login (e.g., on a new phone)
    var syncedThemeForUid by rememberSaveable { mutableStateOf("") }
    val loadedAccount = (accountState as? UiState.Success)?.data
    LaunchedEffect(loadedAccount?.id, loadedAccount?.themeMode) {
        if (loadedAccount != null && syncedThemeForUid != loadedAccount.id) {
            syncedThemeForUid = loadedAccount.id
            luckyPrefs.syncFromServerProfile(loadedAccount.themeMode)
        }
    }

    // Check if a newly signed-in labourer can claim a contractor-managed profile
    LaunchedEffect(loadedAccount?.id, loadedAccount?.effectiveRole) {
        if (loadedAccount?.effectiveRole == UserRole.LABOUR) {
            vm.checkClaimableManagedProfile(loadedAccount.mobileNumber)
        }
    }

    // Request notification permission on Android 13+ and sync FCM token when permitted
    LaunchedEffect(currentUserId) {
        MitrFirebaseMessagingService.ensureChannels(context.applicationContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                MitrFirebaseMessagingService.syncCurrentFcmToken(context.applicationContext, currentUserId)
            } else {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            MitrFirebaseMessagingService.syncCurrentFcmToken(context.applicationContext, currentUserId)
        }
    }

    // Sync user's saved themePreference from Firestore `users/{uid}` across devices on login
    LaunchedEffect(currentUserId, firebaseProfileRepo) {
        var appliedFromFirestore = false
        try {
            firebaseProfileRepo.observeUserProfile(currentUserId).collect { fsProfile ->
                if (fsProfile != null && !appliedFromFirestore) {
                    appliedFromFirestore = true
                    luckyPrefs.syncFromServerProfile(fsProfile.themePreference)
                }
            }
        } catch (_: Exception) {
            // Offline or non-Firebase session — keep local theme preference
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarMessage?.id) {
        snackbarMessage?.let {
            snackbarHostState.showSnackbar(it.text)
            vm.clearSnackbar()
        }
    }

    var currentTab by remember { mutableStateOf(MainTab.HOME) }
    var showNotifications by remember { mutableStateOf(false) }
    var showCreateProblemScreen by remember { mutableStateOf(false) }
    var editingProblemPost by remember { mutableStateOf<ProblemPost?>(null) }
    var editingExistingMedia by remember { mutableStateOf<List<PostMedia>>(emptyList()) }
    var editingPrivateContact by remember { mutableStateOf<ProblemPrivateContact?>(null) }
    var inspectedProblemPostId by remember { mutableStateOf<String?>(null) }
    var inspectedWorkerId by remember { mutableStateOf<String?>(null) }
    var labourProfileSubTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(editingProblemPost?.id) {
        val target = editingProblemPost
        if (target != null) {
            editingExistingMedia = vm.fetchPostMediaOnce(target.id).getOrDefault(emptyList())
            editingPrivateContact = vm.fetchProblemPrivateContact(target.id).getOrNull()
        } else {
            editingExistingMedia = emptyList()
            editingPrivateContact = null
        }
    }

    BharatKaSathiTheme(
        darkTheme = uiSettings.themeMode.isDark,
        reduceMotionOverride = uiSettings.reduceMotionOverride,
        language = language
    ) {
        CompositionLocalProvider(
            LocalStrings provides stringsFor(language),
            LocalAppLanguage provides language
        ) {
            val s = LocalStrings.current

            when (val st = accountState) {
                is UiState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Text(s.appTitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                }
                is UiState.Error -> {
                    // Silent background reconnection without alarming error wording
                    LaunchedEffect(st.message, isOnline) {
                        delay(2_500L)
                        onRetryConnectivity()
                        vm.initializeWorkspace()
                    }
                    Box(
                        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.widthIn(max = 420.dp)
                        ) {
                            Icon(
                                if (!isOnline) Icons.Default.CloudOff else Icons.Default.Sync,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(48.dp)
                            )
                            Text(
                                if (!isOnline) s.offlineBannerTitle else s.syncingInBackground,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                AppLogger.sanitizeUserMessage(st.message, s.syncingInBackground),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    onRetryConnectivity()
                                    vm.initializeWorkspace()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("workspace_error_refresh_button")
                            ) {
                                Text(s.continueButton, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    signOutUser(credentialManager, scope)
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text(s.signOut)
                            }
                        }
                    }
                }
                is UiState.Success -> {
                    val account = st.data
                    if (account == null) {
                        val initError = workspaceInitError
                        LaunchedEffect(initError, isOnline) {
                            if (initError != null) {
                                delay(2_500L)
                                onRetryConnectivity()
                                vm.initializeWorkspace()
                            }
                        }
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (initError != null) {
                                    Icon(
                                        if (!isOnline) Icons.Default.CloudOff else Icons.Default.Sync,
                                        contentDescription = null,
                                        tint = LuckyGlowDark,
                                        modifier = Modifier.size(48.dp)
                                    )
                                    Text(
                                        if (!isOnline) s.offlineBannerTitle else s.syncingInBackground,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Text(AppLogger.sanitizeUserMessage(initError, s.syncingInBackground), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Button(
                                        onClick = {
                                            onRetryConnectivity()
                                            vm.initializeWorkspace()
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("refresh_restore_button")
                                    ) {
                                        Text(s.continueButton)
                                    }
                                    OutlinedButton(onClick = {
                                        signOutUser(credentialManager, scope)
                                    }) {
                                        Text(s.signOut)
                                    }
                                } else {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                    Text(s.syncingInBackground, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground)
                                }
                            }
                        }
                        return@CompositionLocalProvider
                    }

                // Live Firestore Remote Config + Google Play Update policy evaluation
                val updateDecision = remember(appRemoteConfig) {
                    AppUpdatePolicy.evaluate(
                        currentVersionCode = BuildConfig.VERSION_CODE,
                        config = appRemoteConfig
                    )
                }
                if (updateDecision == AppUpdateDecision.MAINTENANCE) {
                    MaintenanceBlockingScreen(
                        message = appRemoteConfig.maintenanceMessage,
                        onRefresh = { vm.refreshNotifications() }
                    )
                    return@CompositionLocalProvider
                }
                if (updateDecision == AppUpdateDecision.FORCE_UPDATE) {
                    ForceUpdateBlockingScreen(
                        config = appRemoteConfig,
                        currentVersionName = BuildConfig.VERSION_NAME,
                        onUpdateNow = {
                            onTriggerPlayUpdate(true, appRemoteConfig.playStoreUrl)
                        }
                    )
                    return@CompositionLocalProvider
                }

                // Strictly labourers who accepted THIS contractor's work offer (shared across all screens & Lucky AI)
                val acceptedOfferWorkers = remember(allWorkers, hireRequests, currentUserId) {
                    val acceptedHires = hireRequests.filter { hr ->
                        hr.contractorId == currentUserId &&
                            (hr.statusEnum == HireStatus.ACCEPTED || hr.statusEnum == HireStatus.COMPLETED)
                    }
                    val workersById = allWorkers.associateBy { it.id }
                    acceptedHires
                        .distinctBy { it.labourId }
                        .map { hr ->
                            workersById[hr.labourId] ?: LabourProfile(
                                id = hr.labourId,
                                userId = hr.labourOwnerUid,
                                fullName = hr.labourName.ifBlank { "Worker" },
                                expectedDailyWage = hr.offeredDailyWage.coerceAtLeast(100)
                            )
                        }
                }
                val scopedAttendanceSheets = remember(attendanceSheets, account.effectiveRole, currentUserId) {
                    if (account.effectiveRole == UserRole.CONTRACTOR) {
                        attendanceSheets.filter { it.contractorId == currentUserId }
                    } else {
                        attendanceSheets
                    }
                }

                // 3-Role Onboarding Screen (Labourer, Contractor, or Guest/Visitor)
                if (!account.profileCompleted) {
                    val ownLabourId = "u_$currentUserId"
                    WithLuckyAssistantOverlay(
                        isSignedIn = true,
                        language = language,
                        userRole = initialRole ?: UserRole.LABOUR,
                        currentScreen = "Onboarding",
                        workers = allWorkers,
                        sharedVoiceEngine = sharedVoiceEngine,
                        controller = luckyController,
                        onAskLucky = { q, summary -> vm.askLucky(q, summary, "Onboarding") },
                        onStreamLucky = { q, hist, summary, onDelta -> vm.streamLucky(q, hist, summary, "Onboarding", onDelta) },
                        onChangeLanguage = vm::setLanguage
                    ) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { _ ->
                            OnboardingScreen(
                                account = account,
                                initialSelectedRole = initialRole,
                                existingLabourProfile = myOwnLabourProfile?.takeIf { !it.sampleRecord }
                                    ?: LabourProfile(
                                        fullName = account.displayName,
                                        photoUri = account.googlePhotoUrl
                                    ),
                                existingPaymentDetails = ownPaymentMap[ownLabourId],
                                selectedLanguage = language,
                                onLanguageChange = vm::setLanguage,
                                onSaveLabour = { prof, pay -> vm.saveLabourProfile(prof, pay) },
                                onSaveContractor = { name, company, city, mob, consent ->
                                    vm.completeContractorOnboarding(name, company, city, mob, consent)
                                },
                                onSaveGuest = { name, mob, addr ->
                                    vm.completeGuestOnboarding(name, mob, addr)
                                },
                                onQuickComplete = { name, role ->
                                    vm.completeQuickOnboarding(name, role)
                                },
                                isBusy = isSavingProfile
                            )
                        }
                    }
                    return@CompositionLocalProvider
                }

                // Sub-screen: Notifications Center (Delete, Clear All, Refresh + Offer Accept / Reject / Reply)
                if (showNotifications) {
                    WithLuckyAssistantOverlay(
                        isSignedIn = true,
                        language = language,
                        userRole = account.effectiveRole,
                        currentScreen = "Notifications",
                        workers = if (account.effectiveRole == UserRole.CONTRACTOR) allWorkers else emptyList(),
                        attendanceWorkers = if (account.effectiveRole == UserRole.CONTRACTOR) acceptedOfferWorkers else emptyList(),
                        attendanceSheets = scopedAttendanceSheets,
                        selectedMonth = selectedMonth,
                        sharedVoiceEngine = sharedVoiceEngine,
                        controller = luckyController,
                        onAskLucky = { q, summary -> vm.askLucky(q, summary, "Notifications") },
                        onStreamLucky = { q, hist, summary, onDelta -> vm.streamLucky(q, hist, summary, "Notifications", onDelta) },
                        onExecuteAttendanceAction = { action ->
                            if (account.effectiveRole == UserRole.CONTRACTOR) vm.executeLuckyAttendanceAction(action)
                            else "Switch to Contractor mode to update attendance."
                        },
                        onConfirmAndSendOffer = { draft ->
                            if (account.effectiveRole == UserRole.CONTRACTOR) vm.sendConfirmedDraftOffer(draft)
                        },
                        onChangeLanguage = vm::setLanguage
                    ) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { _ ->
                            RoutedNotificationsScreen(
                                notifications = routedNotifications,
                                preferences = notificationPreferences,
                                isBusy = isBusy,
                                onMarkRead = vm::markRoutedNotificationRead,
                                onMarkAllRead = vm::markAllRoutedNotificationsRead,
                                onDeleteNotification = vm::deleteRoutedNotification,
                                onClearAll = vm::clearAllRoutedNotifications,
                                onSavePreferences = vm::saveNotificationPreferences,
                                onNotificationAction = { item ->
                                    vm.markRoutedNotificationRead(item)
                                    val route = item.actionRoute
                                    when {
                                        route == "open_calculator" -> {
                                            showNotifications = false
                                            currentTab = MainTab.CALCULATOR
                                        }
                                        route == "open_problems" -> {
                                            showNotifications = false
                                            currentTab = MainTab.PROBLEMS
                                        }
                                        route.startsWith("problem:") -> {
                                            showNotifications = false
                                            inspectedProblemPostId = route.removePrefix("problem:")
                                        }
                                        route.startsWith("confirm_salary:") -> {
                                            vm.confirmOrDisputeSalary(
                                                route.removePrefix("confirm_salary:"),
                                                LabourConfirmation.CONFIRMED
                                            )
                                        }
                                        route.startsWith("accept_hire:") -> {
                                            vm.respondHireOffer(
                                                route.removePrefix("accept_hire:"),
                                                HireStatus.ACCEPTED
                                            )
                                        }
                                        route.startsWith("hire_chat:") || route.startsWith("hire:") -> {
                                            val targetId = route
                                                .removePrefix("hire_chat:")
                                                .removePrefix("hire:")
                                            val targetHire = hireRequests.firstOrNull { it.id == targetId }
                                            if (targetHire != null) {
                                                showNotifications = false
                                                vm.openHireChat(targetHire)
                                            } else {
                                                showNotifications = false
                                                currentTab = MainTab.HOME
                                            }
                                        }
                                    }
                                },
                                onRefresh = vm::refreshNotifications,
                                onBack = { showNotifications = false }
                            )
                        }
                    }
                    return@CompositionLocalProvider
                }

                // Sub-screen: Guest Create or Edit Problem Post
                if ((showCreateProblemScreen || editingProblemPost != null) && account.effectiveRole == UserRole.GUEST) {
                    WithLuckyAssistantOverlay(
                        isSignedIn = true,
                        language = language,
                        userRole = account.effectiveRole,
                        currentScreen = "Post Problem",
                        workers = emptyList(),
                        sharedVoiceEngine = sharedVoiceEngine,
                        controller = luckyController,
                        onAskLucky = { q, summary -> vm.askLucky(q, summary, "Post Problem") },
                        onStreamLucky = { q, hist, summary, onDelta -> vm.streamLucky(q, hist, summary, "Post Problem", onDelta) },
                        onChangeLanguage = vm::setLanguage
                    ) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { _ ->
                            CreateOrEditProblemScreen(
                                existingPost = editingProblemPost,
                                existingMedia = editingExistingMedia,
                                existingPrivateContact = editingPrivateContact,
                                defaultLocation = account.city.ifBlank { account.address },
                                defaultPhone = account.mobileNumber,
                                defaultFullAddress = account.address,
                                isUploading = isUploadingProblem,
                                uploadProgress = mediaUploadProgress,
                                onSubmitCreate = { title, desc, cat, loc, prefDate, phone, fullAddr, urg, media ->
                                    vm.createProblemPost(title, desc, cat, loc, prefDate, phone, fullAddr, urg, media) {
                                        showCreateProblemScreen = false
                                        editingProblemPost = null
                                        currentTab = MainTab.PROBLEMS
                                    }
                                },
                                onSubmitEdit = { post, title, desc, cat, loc, prefDate, phone, fullAddr, urg, retained, added, removedIds ->
                                    vm.updateProblemPost(post, title, desc, cat, loc, prefDate, phone, fullAddr, urg, retained, added, removedIds) {
                                        showCreateProblemScreen = false
                                        editingProblemPost = null
                                    }
                                },
                                onBack = {
                                    showCreateProblemScreen = false
                                    editingProblemPost = null
                                }
                            )
                        }
                    }
                    return@CompositionLocalProvider
                }

                // Sub-screen: Problem Post Full Detail (Unlocked for Guest, Labour, and Contractor)
                val inspectedProblem = inspectedProblemPostId?.let { pid -> problemPosts.firstOrNull { it.id == pid } }
                if (inspectedProblem != null) {
                    val detailMedia by remember(inspectedProblem.id) {
                        vm.observePostMedia(inspectedProblem.id)
                    }.collectAsStateWithLifecycle(initialValue = emptyList())
                    val requestsForPost = remember(solveRequests, inspectedProblem.id) {
                        solveRequests.filter { it.postId == inspectedProblem.id }
                    }
                    val hasMyPendingOffer = remember(requestsForPost, currentUserId) {
                        requestsForPost.any { it.labourId == currentUserId && it.statusEnum == SolveRequestStatus.PENDING }
                    }
                    var privateContact by remember(inspectedProblem.id) { mutableStateOf<ProblemPrivateContact?>(null) }
                    LaunchedEffect(inspectedProblem.id, inspectedProblem.status, inspectedProblem.acceptedLabourId) {
                        privateContact = if (GuestProblemPolicy.canSeeGuestPrivateContact(inspectedProblem, currentUserId)) {
                            vm.fetchProblemPrivateContact(inspectedProblem.id).getOrNull()
                        } else {
                            null
                        }
                    }
                    WithLuckyAssistantOverlay(
                        isSignedIn = true,
                        language = language,
                        userRole = account.effectiveRole,
                        currentScreen = "Problem Details",
                        workers = if (account.effectiveRole == UserRole.CONTRACTOR) allWorkers else emptyList(),
                        attendanceWorkers = if (account.effectiveRole == UserRole.CONTRACTOR) acceptedOfferWorkers else emptyList(),
                        attendanceSheets = scopedAttendanceSheets,
                        selectedMonth = selectedMonth,
                        sharedVoiceEngine = sharedVoiceEngine,
                        controller = luckyController,
                        onAskLucky = { q, summary -> vm.askLucky(q, summary, "Problem Details") },
                        onStreamLucky = { q, hist, summary, onDelta -> vm.streamLucky(q, hist, summary, "Problem Details", onDelta) },
                        onExecuteAttendanceAction = { action ->
                            if (account.effectiveRole == UserRole.CONTRACTOR) vm.executeLuckyAttendanceAction(action)
                            else "Switch to Contractor mode to update attendance."
                        },
                        onChangeLanguage = vm::setLanguage
                    ) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { _ ->
                            ProblemDetailScreen(
                                role = account.effectiveRole,
                                currentUserId = currentUserId,
                                post = inspectedProblem,
                                mediaItems = detailMedia,
                                solveRequestsForPost = requestsForPost,
                                privateContact = privateContact,
                                hasMyPendingOffer = hasMyPendingOffer,
                                isBusy = isBusy,
                                onBack = { inspectedProblemPostId = null },
                                onEditPost = {
                                    inspectedProblemPostId = null
                                    editingProblemPost = inspectedProblem
                                },
                                onDeletePost = {
                                    vm.deleteProblemPost(inspectedProblem) {
                                        inspectedProblemPostId = null
                                    }
                                },
                                onMarkWorkDone = { vm.markProblemWorkDone(inspectedProblem) },
                                onSubmitSolveRequest = { msg, price, time ->
                                    vm.sendSolveRequest(inspectedProblem, msg, price, time)
                                },
                                onAcceptRequest = vm::acceptSolveRequest,
                                onDeclineRequest = vm::declineSolveRequest,
                                onMarkSolved = {
                                    vm.markProblemSolved(inspectedProblem)
                                    inspectedProblemPostId = null
                                }
                            )
                        }
                    }
                    return@CompositionLocalProvider
                }

                // Sub-screen: Create or Edit Contractor-Managed Labour Profile
                if ((showManagedLabourForm || editingManagedProfile != null) &&
                    account.effectiveRole == UserRole.CONTRACTOR
                ) {
                    val editing = editingManagedProfile
                    LaunchedEffect(editing?.id) {
                        if (editing != null) vm.loadManagedPrivateContact(editing.id)
                    }
                    WithLuckyAssistantOverlay(
                        isSignedIn = true,
                        language = language,
                        userRole = account.effectiveRole,
                        currentScreen = "Managed Workers",
                        workers = allWorkers,
                        attendanceWorkers = acceptedOfferWorkers,
                        attendanceSheets = scopedAttendanceSheets,
                        selectedMonth = selectedMonth,
                        sharedVoiceEngine = sharedVoiceEngine,
                        controller = luckyController,
                        onAskLucky = { q, summary -> vm.askLucky(q, summary, "Managed Workers") },
                        onStreamLucky = { q, hist, summary, onDelta -> vm.streamLucky(q, hist, summary, "Managed Workers", onDelta) },
                        onExecuteAttendanceAction = { action -> vm.executeLuckyAttendanceAction(action) },
                        onConfirmAndSendOffer = { draft -> vm.sendConfirmedDraftOffer(draft) },
                        onChangeLanguage = vm::setLanguage
                    ) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets.safeDrawing
                        ) { pad ->
                            Box(modifier = Modifier.fillMaxSize().padding(pad)) {
                                ManagedLabourFormScreen(
                                    editingProfile = editing,
                                    existingContact = editing?.let { revealedManagedContacts[it.id] },
                                    isBusy = isBusy,
                                    onBack = {
                                        showManagedLabourForm = false
                                        editingManagedProfile = null
                                    },
                                    onSave = { name, age, occ, occs, skillLevel, mob, upi, thumb, fullPhoto, perm, availOutside, contactConsent, wage, loc ->
                                        if (editing != null) {
                                            vm.updateManagedLabourProfile(
                                                profileId = editing.id,
                                                name = name,
                                                age = age,
                                                occupation = occ,
                                                occupations = occs,
                                                skillLevel = skillLevel,
                                                mobile = mob,
                                                upiId = upi,
                                                thumbnailDataUrl = thumb.ifBlank { null },
                                                fullPhotoDataUrl = fullPhoto.ifBlank { null },
                                                availableForOtherContractors = availOutside,
                                                contactPublicConsent = contactConsent,
                                                dailyWage = wage,
                                                location = loc,
                                                onSaved = {
                                                    showManagedLabourForm = false
                                                    editingManagedProfile = null
                                                }
                                            )
                                        } else {
                                            vm.createManagedLabourProfile(
                                                name = name,
                                                age = age,
                                                occupation = occ,
                                                occupations = occs,
                                                skillLevel = skillLevel,
                                                mobile = mob,
                                                upiId = upi,
                                                thumbnailDataUrl = thumb,
                                                fullPhotoDataUrl = fullPhoto,
                                                permissionConfirmed = perm,
                                                availableForOtherContractors = availOutside,
                                                contactPublicConsent = contactConsent,
                                                dailyWage = wage,
                                                location = loc,
                                                onSaved = {
                                                    showManagedLabourForm = false
                                                    editingManagedProfile = null
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                    return@CompositionLocalProvider
                }

                // Sub-screen: Contractor Labourer Profile Detail
                val inspectedWorker = inspectedWorkerId?.let { wid -> allWorkers.firstOrNull { it.id == wid } }
                if (inspectedWorker != null && account.effectiveRole == UserRole.CONTRACTOR) {
                    val detailReviews = remember(workerRatings, inspectedWorker.id) {
                        workerRatings
                            .filter { it.labourId == inspectedWorker.id }
                            .sortedByDescending { it.createdAt?.seconds ?: 0L }
                    }
                    val detailOffers = remember(hireRequests, inspectedWorker.id, currentUserId) {
                        hireRequests
                            .filter { it.contractorId == currentUserId && it.labourId == inspectedWorker.id }
                            .sortedByDescending { it.createdAt?.seconds ?: 0L }
                    }
                    WithLuckyAssistantOverlay(
                        isSignedIn = true,
                        language = language,
                        userRole = account.effectiveRole,
                        currentScreen = "Worker Profile",
                        workers = allWorkers,
                        attendanceWorkers = acceptedOfferWorkers,
                        attendanceSheets = scopedAttendanceSheets,
                        selectedMonth = selectedMonth,
                        sharedVoiceEngine = sharedVoiceEngine,
                        controller = luckyController,
                        onAskLucky = { q, summary -> vm.askLucky(q, summary, "Worker Profile") },
                        onStreamLucky = { q, hist, summary, onDelta -> vm.streamLucky(q, hist, summary, "Worker Profile", onDelta) },
                        onExecuteAttendanceAction = { action -> vm.executeLuckyAttendanceAction(action) },
                        onChangeLanguage = vm::setLanguage,
                        onConfirmAndSendOffer = { draft -> vm.sendConfirmedDraftOffer(draft) }
                    ) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { _ ->
                            WorkerDetailScreen(
                                worker = inspectedWorker,
                                paymentDetails = approvedPaymentMap[inspectedWorker.id],
                                revealedPhone = revealedWorkerPhones[inspectedWorker.id],
                                isRevealingPhone = revealingLabourId == inspectedWorker.id,
                                onRevealWorkerPhone = { vm.revealWorkerPhone(inspectedWorker.id, inspectedWorker.isManagedProfile) },
                                reviews = detailReviews,
                                existingOffers = detailOffers,
                                defaultContractorCity = account.city,
                                defaultContractorAddress = account.address,
                                isBusy = isBusy,
                                isHireInFlight = inspectedWorker.id in inFlightHireWorkerIds,
                                onSendWorkOffer = { job, area, fullAddr, wage, startDate, notes ->
                                    vm.sendHireOffer(inspectedWorker, job, area, fullAddr, wage, startDate, notes)
                                },
                                onMarkHireCompleted = vm::markHireCompleted,
                                onRateWorker = { hr, stars, comment -> vm.submitWorkerRating(hr, stars, comment) },
                                onOpenHireChat = vm::openHireChat,
                                onReportFake = { note -> vm.reportFakeProfile(inspectedWorker, note) },
                                onBlockWorker = {
                                    vm.blockUser(inspectedWorker.userId.ifBlank { inspectedWorker.id }, inspectedWorker.fullName) {
                                        inspectedWorkerId = null
                                    }
                                },
                                onBack = { inspectedWorkerId = null }
                            )
                            val detailActiveChat = activeHireChatId?.let { cid -> hireRequests.firstOrNull { it.id == cid } }
                            if (detailActiveChat != null) {
                                HireChatSheet(
                                    hire = detailActiveChat,
                                    currentUserId = currentUserId,
                                    currentUserRole = account.effectiveRole,
                                    messages = activeHireMessages,
                                    isLoading = hireChatLoading,
                                    isOnline = isOnline,
                                    isHireActionInFlight = detailActiveChat.id in inFlightHireResponseIds,
                                    errorMessage = hireChatError,
                                    onSendMessage = { txt -> vm.sendHireChatMessage(detailActiveChat, txt) },
                                    onRetryMessage = { msg -> vm.retryFailedHireMessage(detailActiveChat, msg) },
                                    onAcceptHire = { vm.respondHireOffer(detailActiveChat.id, HireStatus.ACCEPTED) },
                                    onRejectHire = { vm.respondHireOffer(detailActiveChat.id, HireStatus.REJECTED) },
                                    onDismiss = vm::closeHireChat
                                )
                            }
                        }
                    }
                    return@CompositionLocalProvider
                }

                val role = account.effectiveRole
                LaunchedEffect(role) {
                    if (role == UserRole.GUEST && (currentTab == MainTab.ATTENDANCE || currentTab == MainTab.DIRECTORY_OR_PROFILE)) {
                        currentTab = MainTab.HOME
                    } else if (role == UserRole.LABOUR && currentTab == MainTab.ATTENDANCE) {
                        currentTab = MainTab.HOME
                    }
                }

                val myGuestProblemPosts = remember(problemPosts, currentUserId) {
                    problemPosts.filter { it.guestId == currentUserId }
                }
                val myGuestSolveRequests = remember(solveRequests, currentUserId) {
                    solveRequests.filter { it.guestId == currentUserId }
                }
                val myLabourSentRequests = remember(solveRequests, currentUserId) {
                    solveRequests.filter { it.labourId == currentUserId }
                }

                data class NavItem(
                    val tab: MainTab,
                    val label: String,
                    val selectedIcon: ImageVector,
                    val unselectedIcon: ImageVector,
                    val tag: String
                )

                val navItems = when (role) {
                    UserRole.GUEST -> listOf(
                        NavItem(MainTab.HOME, s.tabHome, Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
                        NavItem(MainTab.PROBLEMS, s.tabProblems, Icons.Filled.BuildCircle, Icons.Outlined.BuildCircle, "nav_problems"),
                        NavItem(MainTab.CALCULATOR, s.tabCalculator, Icons.Filled.Calculate, Icons.Outlined.Calculate, "nav_calculator"),
                        NavItem(MainTab.SETTINGS, s.tabSettings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
                    )
                    UserRole.CONTRACTOR -> listOf(
                        NavItem(MainTab.HOME, s.tabHome, Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
                        NavItem(MainTab.DIRECTORY_OR_PROFILE, s.tabFindLabour, Icons.Filled.PersonSearch, Icons.Outlined.PersonSearch, "nav_find_labour"),
                        NavItem(MainTab.PROBLEMS, s.tabProblems, Icons.Filled.Handyman, Icons.Outlined.Handyman, "nav_problems"),
                        NavItem(MainTab.ATTENDANCE, s.tabAttendance, Icons.Filled.CalendarMonth, Icons.Outlined.CalendarMonth, "nav_attendance"),
                        NavItem(MainTab.CALCULATOR, s.tabCalculator, Icons.Filled.Calculate, Icons.Outlined.Calculate, "nav_calculator")
                    )
                    UserRole.LABOUR -> listOf(
                        NavItem(MainTab.HOME, s.tabHome, Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
                        NavItem(MainTab.PROBLEMS, s.tabProblems, Icons.Filled.Handyman, Icons.Outlined.Handyman, "nav_problems"),
                        NavItem(MainTab.DIRECTORY_OR_PROFILE, s.tabMyProfile, Icons.Filled.Badge, Icons.Outlined.Badge, "nav_my_profile"),
                        NavItem(MainTab.SETTINGS, s.tabSettings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
                    )
                }

                val headerTitle = when (currentTab) {
                    MainTab.HOME -> s.appTitle
                    MainTab.PROBLEMS -> s.tabProblems
                    MainTab.ATTENDANCE -> s.tabAttendance
                    MainTab.CALCULATOR -> s.tabCalculator
                    MainTab.DIRECTORY_OR_PROFILE -> if (role == UserRole.CONTRACTOR) s.tabFindLabour else s.tabMyProfile
                    MainTab.SETTINGS -> s.tabSettings
                }
                val headerSub = when (currentTab) {
                    MainTab.HOME -> when (role) {
                        UserRole.CONTRACTOR -> s.roleContractor
                        UserRole.GUEST -> s.roleGuest
                        UserRole.LABOUR -> s.roleLabour
                    }
                    MainTab.PROBLEMS -> s.tabProblems
                    MainTab.ATTENDANCE -> "${LocaleFormatters.formatMonthLabel(selectedMonth, language)} • ${s.myWorkers}"
                    MainTab.CALCULATOR -> s.generateSalary
                    MainTab.DIRECTORY_OR_PROFILE -> if (role == UserRole.CONTRACTOR) {
                        s.searchWorkersHint
                    } else {
                        s.tabMyProfile
                    }
                    MainTab.SETTINGS -> "${s.language} • ${s.appearance}"
                }

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useRail = maxWidth >= 600.dp

                    val activeScreenName = when (currentTab) {
                        MainTab.HOME -> "Home"
                        MainTab.PROBLEMS -> "Problems"
                        MainTab.ATTENDANCE -> "Attendance"
                        MainTab.CALCULATOR -> "Salary Calculator"
                        MainTab.DIRECTORY_OR_PROFILE -> if (role == UserRole.CONTRACTOR) "Find Labour" else "My Profile"
                        MainTab.SETTINGS -> "Settings"
                    }

                    WithLuckyAssistantOverlay(
                        isSignedIn = true,
                        language = language,
                        userRole = role,
                        currentScreen = activeScreenName,
                        workers = if (role == UserRole.CONTRACTOR) allWorkers else emptyList(),
                        attendanceWorkers = if (role == UserRole.CONTRACTOR) acceptedOfferWorkers else emptyList(),
                        attendanceSheets = scopedAttendanceSheets,
                        selectedMonth = selectedMonth,
                        sharedVoiceEngine = sharedVoiceEngine,
                        controller = luckyController,
                        onAskLucky = { q, summary -> vm.askLucky(q, summary, activeScreenName) },
                        onStreamLucky = { q, hist, summary, onDelta -> vm.streamLucky(q, hist, summary, activeScreenName, onDelta) },
                        onChangeLanguage = vm::setLanguage,
                        onConfirmAndSendOffer = { draft ->
                            if (role == UserRole.CONTRACTOR) vm.sendConfirmedDraftOffer(draft)
                        },
                        onExecuteAttendanceAction = { action ->
                            if (role == UserRole.CONTRACTOR) vm.executeLuckyAttendanceAction(action)
                            else "Switch to Contractor mode to update attendance."
                        },
                        bottomBarPaddingDp = if (!useRail) 82 else 14,
                        showFloatingBubble = currentTab != MainTab.HOME
                    ) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            topBar = {
                                BharatTopHeader(
                                    title = headerTitle,
                                    subtitle = headerSub,
                                    notificationCount = notificationCount,
                                    onLuckyClick = if (currentTab != MainTab.HOME) {
                                        { luckyController.openChat() }
                                    } else {
                                        null
                                    },
                                    onNotificationClick = { showNotifications = true },
                                    onSettingsClick = if (role == UserRole.CONTRACTOR) {
                                        { currentTab = MainTab.SETTINGS }
                                    } else {
                                        null
                                    }
                                )
                            },
                            bottomBar = {
                                if (!useRail) {
                                    NavigationBar(
                                        containerColor = MaterialTheme.colorScheme.surface,
                                        tonalElevation = 4.dp
                                    ) {
                                        navItems.forEach { item ->
                                            val selected = currentTab == item.tab
                                            NavigationBarItem(
                                                selected = selected,
                                                onClick = { currentTab = item.tab },
                                                icon = {
                                                    Icon(
                                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                                        contentDescription = item.label
                                                    )
                                                },
                                                label = {
                                                    Text(
                                                        text = item.label,
                                                        fontSize = 11.sp,
                                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                colors = NavigationBarItemDefaults.colors(
                                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                                ),
                                                modifier = Modifier.testTag(item.tag)
                                            )
                                        }
                                    }
                                }
                            }
                        ) { innerPadding ->
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            ) {
                                if (useRail) {
                                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                                        navItems.forEach { item ->
                                            val selected = currentTab == item.tab
                                            NavigationRailItem(
                                                selected = selected,
                                                onClick = { currentTab = item.tab },
                                                icon = {
                                                    Icon(
                                                        if (selected) item.selectedIcon else item.unselectedIcon,
                                                        contentDescription = item.label
                                                    )
                                                },
                                                label = { Text(item.label, maxLines = 1, fontSize = 11.sp) },
                                                colors = NavigationRailItemDefaults.colors(
                                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                                ),
                                                modifier = Modifier.testTag(item.tag)
                                            )
                                        }
                                    }
                                }

                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .consumeWindowInsets(innerPadding)
                                        .imePadding()
                                ) {
                                    OfflineStatusBanner(
                                        isOnline = isOnline,
                                        pendingQueueCount = pendingOfflineActionsCount,
                                        onRetry = {
                                            onRetryConnectivity()
                                            vm.onNetworkRestored()
                                        },
                                        modifier = Modifier.widthIn(max = if (useRail) 860.dp else Dp.Unspecified)
                                    )
                                    if (currentTab != MainTab.HOME) {
                                        FlexibleUpdateReadyBanner(
                                            playState = playUpdateState,
                                            onRestartToInstall = { updateController.completeFlexibleUpdate() }
                                        )
                                        val showAnnouncement = appRemoteConfig.announcementActive &&
                                            appRemoteConfig.announcementBanner.isNotBlank() &&
                                            dismissedAnnouncement != appRemoteConfig.announcementBanner
                                        if (showAnnouncement) {
                                            LiveAnnouncementBanner(
                                                message = appRemoteConfig.announcementBanner,
                                                onDismiss = { dismissedAnnouncement = appRemoteConfig.announcementBanner }
                                            )
                                        }
                                        val showOptionalUpdate = (updateDecision == AppUpdateDecision.OPTIONAL_UPDATE || playUpdateState.updateAvailableOnPlay) &&
                                            dismissedOptionalUpdateCode != appRemoteConfig.latestVersionCode &&
                                            !playUpdateState.isDownloading &&
                                            !playUpdateState.isDownloadedReadyToInstall
                                        if (showOptionalUpdate) {
                                            OptionalUpdateBanner(
                                                config = appRemoteConfig,
                                                onUpdateNow = {
                                                    onTriggerPlayUpdate(false, appRemoteConfig.playStoreUrl)
                                                },
                                                onDismiss = {
                                                    dismissedOptionalUpdateCode = appRemoteConfig.latestVersionCode
                                                }
                                            )
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .widthIn(max = if (useRail) 860.dp else Dp.Unspecified)
                                    ) {
                                        when (currentTab) {
                                        MainTab.HOME -> {
                                            val guestActiveCount = remember(myGuestProblemPosts) {
                                                myGuestProblemPosts.count { GuestProblemPolicy.isVisibleInLists(it) }
                                            }
                                            CleanHomeScreen(
                                                role = role,
                                                language = language,
                                                workers = if (role == UserRole.CONTRACTOR) allWorkers else emptyList(),
                                                attendanceWorkers = if (role == UserRole.CONTRACTOR) acceptedOfferWorkers else emptyList(),
                                                attendanceSheets = if (role == UserRole.CONTRACTOR) {
                                                    attendanceSheets.filter { it.contractorId == currentUserId }
                                                } else {
                                                    attendanceSheets
                                                },
                                                selectedMonth = selectedMonth,
                                                ownLabourProfile = myOwnLabourProfile,
                                                hireRequests = hireRequests,
                                                inFlightHireResponseIds = inFlightHireResponseIds,
                                                guestActiveProblemsCount = guestActiveCount,
                                                sharedVoiceEngine = sharedVoiceEngine,
                                                luckyController = luckyController,
                                                onSwitchRole = { target ->
                                                    vm.switchRole(target)
                                                },
                                                onUpdateSkillLevel = vm::updateOwnSkillLevel,
                                                onAcceptHire = { hid -> vm.respondHireOffer(hid, HireStatus.ACCEPTED) },
                                                onRejectHire = { hid -> vm.respondHireOffer(hid, HireStatus.REJECTED) },
                                                onOpenHireChat = vm::openHireChat,
                                                onGuestPostProblemClick = {
                                                    editingProblemPost = null
                                                    showCreateProblemScreen = true
                                                },
                                                onGuestViewProblemsClick = {
                                                    currentTab = MainTab.PROBLEMS
                                                },
                                                onAskLucky = { q, summary -> vm.askLucky(q, summary, "Home") },
                                                onStreamLucky = { q, hist, summary, onDelta ->
                                                    vm.streamLucky(q, hist, summary, "Home", onDelta)
                                                },
                                                onChangeLanguage = vm::setLanguage,
                                                onConfirmAndSendOffer = { draft ->
                                                    if (role == UserRole.CONTRACTOR) vm.sendConfirmedDraftOffer(draft)
                                                },
                                                onExecuteAttendanceAction = { action ->
                                                    if (role == UserRole.CONTRACTOR) vm.executeLuckyAttendanceAction(action)
                                                    else "Switch to Contractor mode to update attendance."
                                                }
                                            )
                                        }
                                        MainTab.PROBLEMS -> {
                                            when (role) {
                                                UserRole.GUEST -> GuestMyProblemsScreen(
                                                    currentUserId = currentUserId,
                                                    myPosts = myGuestProblemPosts,
                                                    solveRequests = myGuestSolveRequests,
                                                    isBusy = isBusy,
                                                    onPostProblemClick = {
                                                        editingProblemPost = null
                                                        showCreateProblemScreen = true
                                                    },
                                                    onOpenDetail = { inspectedProblemPostId = it.id },
                                                    onEditPost = { editingProblemPost = it },
                                                    onDeletePost = { vm.deleteProblemPost(it) },
                                                    onAcceptRequest = vm::acceptSolveRequest,
                                                    onDeclineRequest = vm::declineSolveRequest,
                                                    onMarkSolved = vm::markProblemSolved
                                                )
                                                UserRole.LABOUR, UserRole.CONTRACTOR -> LabourProblemsFeedScreen(
                                                    currentUserId = currentUserId,
                                                    problemPosts = problemPosts,
                                                    mySentRequests = myLabourSentRequests,
                                                    isBusy = isBusy,
                                                    onOpenPost = { inspectedProblemPostId = it.id },
                                                    onMarkWorkDone = vm::markProblemWorkDone,
                                                    onSubmitSolveRequest = vm::sendSolveRequest
                                                )
                                            }
                                        }
                                        MainTab.ATTENDANCE -> {
                                            if (role == UserRole.CONTRACTOR) {
                                                val contractorAttendanceSheets = remember(attendanceSheets, currentUserId) {
                                                    attendanceSheets.filter { it.contractorId == currentUserId }
                                                }
                                                val contractorAttendanceLogs = remember(attendanceEditLogs, currentUserId) {
                                                    attendanceEditLogs.filter { it.contractorId == currentUserId }
                                                }
                                                ContractorAttendanceScreen(
                                                    selectedMonth = selectedMonth,
                                                    selectedDay = selectedDay,
                                                    onSelectMonth = vm::selectMonth,
                                                    onSelectDay = vm::selectDay,
                                                    approvedWorkers = acceptedOfferWorkers,
                                                    attendanceSheets = contractorAttendanceSheets,
                                                    onMarkAttendance = { w, status, ot ->
                                                        vm.markAttendance(w, selectedMonth, selectedDay, status, ot)
                                                    },
                                                    onClearAttendanceDay = { w ->
                                                        vm.clearAttendanceDay(w, selectedMonth, selectedDay)
                                                    },
                                                    onMarkAllPresent = { list ->
                                                        vm.markAllWorkersPresent(list, selectedMonth, selectedDay)
                                                    },
                                                    lastUndoSummary = lastAttendanceUndo?.summaryLabel,
                                                    onUndoLastChange = { vm.undoLastAttendanceChange() },
                                                    onAutoGenerateSalary = { w, sheet ->
                                                        val present = sheet?.presentCount ?: 0
                                                        val half = sheet?.halfDayCount ?: 0
                                                        val ot = sheet?.totalOvertimeHours ?: 0.0
                                                        val effectiveWage = sheet?.dailyWage?.takeIf { it >= 100 }
                                                            ?: w.expectedDailyWage.coerceAtLeast(100)
                                                        val otRate = sheet?.overtimeRate?.takeIf { it > 0 }
                                                            ?: (effectiveWage / 8.0 * 1.25).toInt()
                                                        vm.generateOrSaveSalary(
                                                            w, selectedMonth, effectiveWage,
                                                            present, half, ot, otRate, 0, 0, 0
                                                        )
                                                    },
                                                    attendanceEditLogs = contractorAttendanceLogs,
                                                    onNavigateFindLabour = { currentTab = MainTab.DIRECTORY_OR_PROFILE }
                                                )
                                            } else {
                                                // Attendance calendar is strictly Contractor-only
                                                LaunchedEffect(Unit) { currentTab = MainTab.HOME }
                                            }
                                        }
                                        MainTab.CALCULATOR -> {
                                            if (role == UserRole.LABOUR) {
                                                BackHandler { currentTab = MainTab.HOME }
                                            }
                                            val calcWorkers = remember(role, acceptedOfferWorkers, allWorkers, myOwnLabourProfile) {
                                                when (role) {
                                                    UserRole.CONTRACTOR -> acceptedOfferWorkers.ifEmpty { allWorkers }
                                                    UserRole.LABOUR -> listOfNotNull(myOwnLabourProfile)
                                                    UserRole.GUEST -> emptyList()
                                                }
                                            }
                                            SalaryCalculatorScreen(
                                                role = role,
                                                selectedMonth = selectedMonth,
                                                onSelectMonth = vm::selectMonth,
                                                workers = calcWorkers,
                                                attendanceSheets = attendanceSheets,
                                                account = account,
                                                onSaveSalaryRecord = { w, wage, p, h, ot, otRate, bonus, adv, ded ->
                                                    vm.generateOrSaveSalary(w, selectedMonth, wage, p, h, ot, otRate, bonus, adv, ded)
                                                },
                                                activeWagePayment = activeWagePayment,
                                                isStartingWagePayment = isStartingWagePayment,
                                                isRefreshingWagePayment = isRefreshingWagePayment,
                                                wagePaymentStep = wagePaymentStep,
                                                wagePaymentMessage = wagePaymentMessage,
                                                salaryRecords = salaryRecords,
                                                workerPaymentDetailsMap = approvedPaymentMap,
                                                onRecordUpiPayment = { w, wage, p, h, ot, otRate, bonus, adv, ded, upiRef ->
                                                    vm.recordDirectUpiWagePayment(
                                                        labour = w,
                                                        yearMonth = selectedMonth,
                                                        dailyWage = wage,
                                                        daysPresent = p,
                                                        halfDays = h,
                                                        overtimeHours = ot,
                                                        overtimeRate = otRate,
                                                        bonus = bonus,
                                                        advance = adv,
                                                        deductions = ded,
                                                        upiRefRaw = upiRef
                                                    )
                                                },
                                                onPayViaRazorpay = { w, wage, p, h, ot, otRate, bonus, adv, ded ->
                                                    val act = context as? Activity
                                                    if (act != null) {
                                                        vm.startRazorpayWagePayment(
                                                            activity = act,
                                                            labour = w,
                                                            yearMonth = selectedMonth,
                                                            dailyWage = wage,
                                                            daysPresent = p,
                                                            halfDays = h,
                                                            overtimeHours = ot,
                                                            overtimeRate = otRate,
                                                            bonus = bonus,
                                                            advance = adv,
                                                            deductions = ded
                                                        )
                                                    } else {
                                                        vm.postMessage("Could not open payment screen. Please restart the app.", true)
                                                    }
                                                },
                                                onRefreshWagePaymentStatus = vm::refreshActiveWagePaymentStatus,
                                                onDismissWagePaymentStatus = vm::clearWagePaymentStatus,
                                                onPreloadRazorpay = vm::preloadRazorpayCheckout
                                            )
                                        }
                                        MainTab.DIRECTORY_OR_PROFILE -> {
                                            if (role == UserRole.CONTRACTOR) {
                                                LaunchedEffect(contractorDirectorySubTab) {
                                                    if (contractorDirectorySubTab == 1 && managedProfiles.isEmpty()) {
                                                        vm.refreshManagedLabourProfiles()
                                                    }
                                                }
                                                Column(modifier = Modifier.fillMaxSize()) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        FilterChip(
                                                            selected = contractorDirectorySubTab == 0,
                                                            onClick = { contractorDirectorySubTab = 0 },
                                                            label = { Text(s.tabFindLabour, fontWeight = FontWeight.SemiBold) },
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .heightIn(min = 48.dp)
                                                                .testTag("contractor_dir_tab_workers")
                                                        )
                                                        FilterChip(
                                                            selected = contractorDirectorySubTab == 1,
                                                            onClick = { contractorDirectorySubTab = 1 },
                                                            label = { Text(s.managedWorkersTitle, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .heightIn(min = 48.dp)
                                                                .testTag("contractor_dir_tab_managed")
                                                        )
                                                    }
                                                    Box(modifier = Modifier.weight(1f)) {
                                                        if (contractorDirectorySubTab == 0) {
                                                            FindLabourScreen(
                                                                workers = allWorkers,
                                                                paymentDetailsMap = approvedPaymentMap,
                                                                workerRatings = workerRatings,
                                                                filters = findLabourFilters,
                                                                fallbackCity = account.city,
                                                                revealedPhones = revealedWorkerPhones,
                                                                revealingLabourId = revealingLabourId,
                                                                onRevealWorkerPhone = { wid -> vm.revealWorkerPhone(wid) },
                                                                onUpdateFilters = vm::updateFindLabourFilters,
                                                                onClearAllFilters = vm::clearFindLabourFilters,
                                                                onOpenWorkerDetail = { inspectedWorkerId = it.id }
                                                            )
                                                        } else {
                                                            ManagedLabourBrowseScreen(
                                                                currentUserId = currentUserId,
                                                                profiles = managedProfiles,
                                                                hireRequests = managedHireRequests,
                                                                revealedContacts = revealedManagedContacts,
                                                                isLoading = managedProfilesLoading,
                                                                hasMore = managedProfilesHasMore,
                                                                errorMessage = managedProfilesError,
                                                                isBusy = isBusy,
                                                                inFlightHireWorkerIds = inFlightHireWorkerIds,
                                                                inFlightHireResponseIds = inFlightHireResponseIds,
                                                                onAddWorkerClick = {
                                                                    editingManagedProfile = null
                                                                    showManagedLabourForm = true
                                                                },
                                                                onEditWorkerClick = { p ->
                                                                    editingManagedProfile = p
                                                                    showManagedLabourForm = true
                                                                },
                                                                onDeleteWorker = vm::deleteManagedLabourProfile,
                                                                onUpdateAvailabilityAndConsent = vm::updateManagedAvailabilityAndConsent,
                                                                onSendHireRequest = vm::sendManagedHireRequest,
                                                                onRespondHireRequest = vm::respondToManagedHireRequest,
                                                                onRevealContact = vm::loadManagedPrivateContact,
                                                                onRefresh = vm::refreshManagedLabourProfiles,
                                                                onLoadMore = vm::loadMoreManagedLabourProfiles
                                                            )
                                                        }
                                                    }
                                                }
                                            } else if (role == UserRole.LABOUR) {
                                                val ownId = "u_$currentUserId"
                                                val prof = myOwnLabourProfile?.takeIf { !it.sampleRecord }
                                                    ?: LabourProfile(
                                                        fullName = account.displayName,
                                                        photoUri = account.googlePhotoUrl
                                                    )
                                                val pay = ownPaymentMap[ownId]
                                                    ?: PaymentDetails(mobileNumber = account.mobileNumber)
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(MaterialTheme.colorScheme.background)
                                                ) {
                                                    if (!claimableManagedProfileId.isNullOrBlank()) {
                                                        ClaimManagedProfileBanner(
                                                            isBusy = isBusy,
                                                            onClaimClick = {
                                                                vm.claimMyManagedLabourProfile(
                                                                    pay.mobileNumber.ifBlank { account.mobileNumber }
                                                                )
                                                            }
                                                        )
                                                    }
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        FilterChip(
                                                            selected = labourProfileSubTab == 0,
                                                            onClick = { labourProfileSubTab = 0 },
                                                            label = { Text("My Profile", fontWeight = FontWeight.SemiBold) },
                                                            leadingIcon = { Icon(Icons.Default.Badge, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                                            modifier = Modifier.weight(1f).testTag("labour_profile_tab_details")
                                                        )
                                                        FilterChip(
                                                            selected = labourProfileSubTab == 1,
                                                            onClick = { labourProfileSubTab = 1 },
                                                            label = { Text("My Requests (${myLabourSentRequests.size})", fontWeight = FontWeight.SemiBold) },
                                                            leadingIcon = { Icon(Icons.Default.Handyman, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                                            modifier = Modifier.weight(1f).testTag("labour_profile_tab_requests")
                                                        )
                                                    }
                                                    if (labourProfileSubTab == 0) {
                                                        Box(modifier = Modifier.weight(1f)) {
                                                            LabourProfileForm(
                                                                initialProfile = prof,
                                                                initialPayment = pay,
                                                                isBusy = isSavingProfile,
                                                                onSave = { p, payment -> vm.saveLabourProfile(p, payment) },
                                                                lastSavedProfile = lastSavedLabourProfile,
                                                                saveError = labourProfileSaveError,
                                                                onDismissSavedConfirmation = { vm.dismissLabourProfileSavedConfirmation() }
                                                            )
                                                        }
                                                    } else {
                                                        Column(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .verticalScroll(rememberScrollState())
                                                                .padding(horizontal = 16.dp, vertical = 6.dp),
                                                            verticalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            LabourSentSolveRequestsSection(
                                                                sentRequests = myLabourSentRequests,
                                                                onOpenPostId = { pid -> inspectedProblemPostId = pid }
                                                            )
                                                            Spacer(Modifier.height(78.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        MainTab.SETTINGS -> {
                                            if (role == UserRole.CONTRACTOR) {
                                                BackHandler { currentTab = MainTab.HOME }
                                            }
                                            SettingsScreen(
                                                selectedLanguage = language,
                                                voiceSettings = uiSettings,
                                                isBusy = isBusy,
                                                currentVersionLabel = "v${BuildConfig.VERSION_NAME}",
                                                updateAvailable = updateDecision == AppUpdateDecision.OPTIONAL_UPDATE ||
                                                    playUpdateState.updateAvailableOnPlay ||
                                                    playUpdateState.isDownloadedReadyToInstall,
                                                isCheckingUpdate = playUpdateState.isChecking,
                                                onLanguageChange = vm::setLanguage,
                                                onThemeModeChange = { mode ->
                                                    luckyPrefs.setThemeMode(mode)
                                                    vm.setThemeMode(mode)
                                                },
                                                onReduceMotionChange = luckyPrefs::setReduceMotionOverride,
                                                onCheckForUpdates = {
                                                    if (playUpdateState.isDownloadedReadyToInstall) {
                                                        updateController.completeFlexibleUpdate()
                                                    } else if (updateDecision == AppUpdateDecision.OPTIONAL_UPDATE) {
                                                        onTriggerPlayUpdate(false, appRemoteConfig.playStoreUrl)
                                                    } else {
                                                        onManualCheckForUpdate { found, msg ->
                                                            vm.postMessage(msg, isError = false)
                                                            if (!found && appRemoteConfig.latestVersionCode > BuildConfig.VERSION_CODE) {
                                                                onTriggerPlayUpdate(false, appRemoteConfig.playStoreUrl)
                                                            }
                                                        }
                                                    }
                                                },
                                                onBuildBackupJson = { vm.buildBackupJson() },
                                                onRestoreBackupPayload = { payload -> vm.restoreFromBackup(payload) },
                                                onBackupStatusMessage = { msg, isErr -> vm.postMessage(msg, isError = isErr) },
                                                onSignOut = {
                                                    signOutUser(credentialManager, scope)
                                                },
                                                onDeleteAccount = {
                                                    vm.deleteAccount(credentialManager = credentialManager) {
                                                        onAccountDeletedReset()
                                                        signOutUser(credentialManager, scope)
                                                    }
                                                }
                                            )
                                        }
                                    }
                                    }
                                }
                            }
                        }
                        val activeHireChat = activeHireChatId?.let { cid -> hireRequests.firstOrNull { it.id == cid } }
                        if (activeHireChat != null) {
                            HireChatSheet(
                                hire = activeHireChat,
                                currentUserId = currentUserId,
                                currentUserRole = role,
                                messages = activeHireMessages,
                                isLoading = hireChatLoading,
                                isOnline = isOnline,
                                isHireActionInFlight = activeHireChat.id in inFlightHireResponseIds,
                                errorMessage = hireChatError,
                                onSendMessage = { txt -> vm.sendHireChatMessage(activeHireChat, txt) },
                                onRetryMessage = { msg -> vm.retryFailedHireMessage(activeHireChat, msg) },
                                onAcceptHire = { vm.respondHireOffer(activeHireChat.id, HireStatus.ACCEPTED) },
                                onRejectHire = { vm.respondHireOffer(activeHireChat.id, HireStatus.REJECTED) },
                                onDismiss = vm::closeHireChat
                            )
                        }
                    }
                }
            }
        }
    }
}
}
