package com.example.ui.components

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.data.*
import com.example.ui.i18n.AppLanguage
import com.example.ui.theme.*
import com.example.util.LuckyVoiceEngine
import com.example.util.LuckyVoicePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

data class LuckyChatMessage(
    val id: String,
    val fromUser: Boolean,
    val text: String,
    val isStreaming: Boolean = false,
    val isError: Boolean = false,
    val errorKind: LuckyErrorKind? = null,
    val promptForRetry: String = "",
    val draftOffer: DraftOfferRequest? = null,
    val offerConfirmed: Boolean = false,
    val offerCancelled: Boolean = false,
    val screenshotUri: String = "",
    val heardFromVoice: Boolean = false,
    val pendingAttendanceAction: LuckyPendingAttendanceAction? = null,
    val actionConfirmed: Boolean = false,
    val actionCancelled: Boolean = false,
    val disambiguationCandidates: List<LabourProfile> = emptyList(),
    val disambiguationIntent: LuckyCommandIntent? = null,
    val disambiguationResolved: Boolean = false
)

data class LuckyChatSession(
    val id: String,
    val title: String,
    val updatedAtMs: Long,
    val messages: List<LuckyChatMessage>
)

object LuckyChatSessionStore {
    private val sessions = mutableStateListOf<LuckyChatSession>()
    private var activeSessionId by mutableStateOf<String?>(null)
    var revision by mutableIntStateOf(0)
        private set

    fun allSessions(): List<LuckyChatSession> = sessions.sortedByDescending { it.updatedAtMs }

    fun getOrCreateActive(greeting: String): LuckyChatSession {
        val existing = sessions.firstOrNull { it.id == activeSessionId }
        if (existing != null) return existing
        return createNewSession(greeting)
    }

    fun createNewSession(greeting: String): LuckyChatSession {
        val id = "chat_${System.currentTimeMillis()}_${sessions.size}"
        val session = LuckyChatSession(
            id = id,
            title = "New Chat",
            updatedAtMs = System.currentTimeMillis(),
            messages = listOf(
                LuckyChatMessage(
                    id = "greeting_$id",
                    fromUser = false,
                    text = greeting
                )
            )
        )
        sessions.add(0, session)
        activeSessionId = id
        revision++
        return session
    }

    fun selectSession(id: String): LuckyChatSession? {
        val found = sessions.firstOrNull { it.id == id } ?: return null
        activeSessionId = id
        revision++
        return found
    }

    fun updateSession(id: String, messages: List<LuckyChatMessage>) {
        val idx = sessions.indexOfFirst { it.id == id }
        val firstUserPrompt = messages.firstOrNull { it.fromUser }?.text?.trim().orEmpty()
        val title = if (firstUserPrompt.isNotBlank()) firstUserPrompt.take(42) else "New Chat"
        val updated = LuckyChatSession(
            id = id,
            title = title,
            updatedAtMs = System.currentTimeMillis(),
            messages = messages
        )
        if (idx >= 0) sessions[idx] = updated else sessions.add(0, updated)
        revision++
    }

    fun refreshGreetingIfPristine(greeting: String) {
        val active = sessions.firstOrNull { it.id == activeSessionId } ?: return
        if (active.messages.size == 1 &&
            active.messages[0].id.startsWith("greeting_") &&
            active.messages[0].text != greeting
        ) {
            val updatedMsg = active.messages[0].copy(text = greeting)
            updateSession(active.id, listOf(updatedMsg))
        }
    }

    fun deleteSession(id: String, greeting: String): LuckyChatSession {
        sessions.removeAll { it.id == id }
        if (activeSessionId == id) {
            activeSessionId = sessions.firstOrNull()?.id
        }
        revision++
        return getOrCreateActive(greeting)
    }
}

object LuckyVoiceLocale {
    fun bcp47For(lang: AppLanguage): String = when (lang) {
        AppLanguage.EN -> "en-IN"
        AppLanguage.HI -> "hi-IN"
        AppLanguage.TA -> "ta-IN"
        AppLanguage.TE -> "te-IN"
        AppLanguage.ML -> "ml-IN"
        AppLanguage.KN -> "kn-IN"
    }

    fun localeFor(lang: AppLanguage): Locale = Locale.forLanguageTag(bcp47For(lang))

    fun greetingFor(lang: AppLanguage): String = when (lang) {
        AppLanguage.EN -> "Hello! I'm **Lucky**, your voice assistant in **LAC**. Tap the mic or type — say \"Mark Ravi present today\", \"Ravi half day yesterday\", or ask anything about this page!"
        AppLanguage.HI -> "नमस्ते! मैं **लकी** हूँ — **LAC** में आपकी वॉइस असिस्टेंट। माइक दबाएं या लिखें — बोलें \"रवि को आज हाज़िर करो\", \"रवि कल आधा दिन\", या इस पेज के बारे में कुछ भी पूछें!"
        AppLanguage.TA -> "வணக்கம்! நான் **லக்கி**, **LAC** செயலியின் குரல் உதவியாளர். மைக்கை அழுத்தி பேசுங்கள் அல்லது டைப் செய்யுங்கள் — வருகை, சம்பளம் அல்லது எதையும் கேளுங்கள்!"
        AppLanguage.TE -> "నమస్కారం! నేను **లక్కీ**, **LAC** లో మీ వాయిస్ అసిస్టెంట్. మైక్ నొక్కి మాట్లాడండి లేదా టైప్ చేయండి — హాజరు, జీతం లెక్క లేదా ఏదైనా అడగండి!"
        AppLanguage.ML -> "നമസ്കാരം! ഞാൻ **ലക്കി**, **LAC** ആപ്പിലെ വോയ്‌സ് അസിസ്റ്റന്റ്. മൈക്ക് അമർത്തി സംസാരിക്കുക അല്ലെങ്കിൽ ടൈപ്പ് ചെയ്യുക — ഹാജർ, ശമ്പളം അല്ലെങ്കിൽ എന്തും ചോദിക്കൂ!"
        AppLanguage.KN -> "ನಮಸ್ಕಾರ! ನಾನು **ಲಕ್ಕಿ**, **LAC** ಆ್ಯಪ್‌ನ ವಾಯ್ಸ್ ಸಹಾಯಕಿ. ಮೈಕ್ ಒತ್ತಿ ಮಾತನಾಡಿ ಅಥವಾ ಟೈಪ್ ಮಾಡಿ — ಹಾಜರಾತಿ, ಸಂಬಳ ಅಥವಾ ಏನಾದರೂ ಕೇಳಿ!"
    }

    /**
     * Context-aware 1-tap suggestions tailored to the user's current role, screen, and language
     * so Lucky feels immediately useful on every single page of the app.
     */
    fun suggestionsFor(
        role: UserRole,
        currentScreen: String,
        language: AppLanguage
    ): List<String> {
        val screen = currentScreen.lowercase()
        val langSwitchChip = when (language) {
            AppLanguage.EN -> "Switch language to Hindi"
            AppLanguage.HI -> "Switch language to English"
            AppLanguage.TE -> "Switch language to English"
            AppLanguage.TA -> "Switch language to English"
            AppLanguage.ML -> "Switch language to English"
            AppLanguage.KN -> "Switch language to English"
        }

        val screenSpecific = when {
            "attendance" in screen -> listOf(
                "How do I mark attendance?",
                "How do I mark all present or undo?",
                "How does the salary calculator work?"
            )
            "calculator" in screen || "salary" in screen -> listOf(
                "How does the salary calculator work?",
                "How do worker UPI payments work?",
                "How do I share a salary slip?"
            )
            "problem" in screen -> when (role) {
                UserRole.GUEST -> listOf(
                    "How do I post a work problem?",
                    "How does phone & address privacy work?",
                    "How do I accept a helper's offer?"
                )
                else -> listOf(
                    "How do I send an offer on a problem?",
                    "How do hire messages work?",
                    "How do worker UPI payments work?"
                )
            }
            "find labour" in screen || "worker" in screen || "managed" in screen -> listOf(
                "How do I hire labourers?",
                "How do hire messages work?",
                "How do I mark attendance?"
            )
            "profile" in screen -> listOf(
                "How do I get more hire requests?",
                "How do hire messages work?",
                "How do worker UPI payments work?"
            )
            "setting" in screen -> listOf(
                "How do I backup and restore my data?",
                "Switch language to Telugu",
                "Switch language to Hindi"
            )
            "notification" in screen -> listOf(
                "How do hire notifications and replies work?",
                "How do hire messages work?",
                "How do I mark attendance?"
            )
            else -> when (role) {
                UserRole.CONTRACTOR -> listOf(
                    "How do I mark attendance?",
                    "How does the salary calculator work?",
                    "How do I hire labourers?"
                )
                UserRole.LABOUR -> listOf(
                    "How do I accept a hire request?",
                    "How do hire messages work?",
                    "How do worker UPI payments work?"
                )
                UserRole.GUEST -> listOf(
                    "How do I post a work problem?",
                    "How does the salary calculator work?",
                    "How do worker UPI payments work?"
                )
            }
        }

        val list = screenSpecific.toMutableList()
        if (langSwitchChip !in list) list.add(langSwitchChip)
        return list
    }
}

/**
 * Shared confirmation & worker-disambiguation cards rendered inside Lucky chat bubbles
 * (used on both Home Lucky card and the floating Lucky Assistant sheet).
 */
@Composable
fun LuckyAttendanceCommandCards(
    msg: LuckyChatMessage,
    onSelectWorker: (LabourProfile, LuckyCommandIntent) -> Unit,
    onConfirmAction: (LuckyPendingAttendanceAction) -> Unit,
    onCancelAction: () -> Unit
) {
    // 1. Ambiguous / unclear worker picker
    val intent = msg.disambiguationIntent
    if (msg.disambiguationCandidates.isNotEmpty() && intent != null && !msg.disambiguationResolved) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth().testTag("lucky_worker_picker_card")
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Select Worker",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                msg.disambiguationCandidates.forEach { candidate ->
                    OutlinedButton(
                        onClick = { onSelectWorker(candidate, intent) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("lucky_pick_worker_${candidate.id}")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = candidate.fullName,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (candidate.occupation.isNotBlank()) {
                                Text(
                                    text = "${candidate.occupation} • ${BharatConstants.formatInr(candidate.expectedDailyWage)}/day",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 2. Explicit Confirm / Cancel card before modifying or deleting attendance data
    val action = msg.pendingAttendanceAction
    if (action != null) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(
                1.5.dp,
                if (action.isDeleteOrClear) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.fillMaxWidth().testTag("lucky_confirm_attendance_card")
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (action.isDeleteOrClear) "Confirm Clear Attendance" else "Confirm Attendance Change",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (action.isDeleteOrClear) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
                Text(
                    text = action.actionTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Date: ${action.displayDate}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                when {
                    msg.actionConfirmed -> StatusPill("Saved", IndiaGreenDark, IndiaGreenLight)
                    msg.actionCancelled -> StatusPill("Cancelled", TextSecondary, CreamSurfaceVariant)
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onConfirmAction(action) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (action.isDeleteOrClear) AbsentRed else IndiaGreen,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("lucky_confirm_action_button")
                        ) {
                            Text("Confirm", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onCancelAction,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("lucky_cancel_action_button")
                        ) {
                            Text("Cancel", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Helper to create a reliable SpeechRecognizer on all Android devices and emulators.
 * Prefers the standard recognition service (works across all Indian languages), falling back
 * to on-device recognition only when standard recognition is unavailable.
 */
internal fun createReliableSpeechRecognizer(context: android.content.Context): SpeechRecognizer? {
    return runCatching {
        when {
            SpeechRecognizer.isRecognitionAvailable(context) ->
                SpeechRecognizer.createSpeechRecognizer(context)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context) ->
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else -> null
        }
    }.getOrNull()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WithLuckyAssistantOverlay(
    isSignedIn: Boolean,
    language: AppLanguage,
    userRole: UserRole = UserRole.LABOUR,
    currentScreen: String = "",
    workers: List<LabourProfile> = emptyList(),
    attendanceWorkers: List<LabourProfile> = emptyList(),
    attendanceSheets: List<MonthlyAttendance> = emptyList(),
    selectedMonth: String = BharatConstants.currentYearMonth(),
    sharedVoiceEngine: LuckyVoiceEngine? = null,
    controller: LuckyController? = null,
    onAskLucky: suspend (question: String, workersSummary: String) -> Result<LuckyAiResponse>,
    onStreamLucky: (suspend (
        question: String,
        history: List<Pair<String, String>>,
        workersSummary: String,
        onDelta: suspend (String) -> Unit
    ) -> Result<LuckyAiResponse>)? = null,
    onExecuteAttendanceAction: (LuckyPendingAttendanceAction) -> String = { "Saved." },
    onChangeLanguage: (AppLanguage) -> Unit = {},
    onConfirmAndSendOffer: (DraftOfferRequest) -> Unit = {},
    showFloatingBubble: Boolean = true,
    bottomBarPaddingDp: Int = 0,
    content: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val defaultStreamer = remember { AiHelpRepository() }

    var isSheetOpen by remember { mutableStateOf(false) }
    var isMinimised by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var isListening by remember { mutableStateOf(false) }
    var isThinking by remember { mutableStateOf(false) }

    var sheetAutoStartVoice by remember { mutableStateOf(false) }
    var sheetAutoPrompt by remember { mutableStateOf<String?>(null) }

    val ownedEngine = remember(context, sharedVoiceEngine) {
        if (sharedVoiceEngine == null) LuckyVoiceEngine(context) else null
    }
    val voiceEngine = sharedVoiceEngine ?: ownedEngine ?: remember(context) { LuckyVoiceEngine(context) }

    DisposableEffect(ownedEngine) {
        onDispose { ownedEngine?.shutdown() }
    }

    val isSpeaking by voiceEngine.isSpeaking.collectAsState()
    val isSynthesizing by voiceEngine.isSynthesizing.collectAsState()

    // Guarantee busy flags never stay stuck when the sheet closes
    LaunchedEffect(isSheetOpen) {
        if (!isSheetOpen) {
            isThinking = false
            isListening = false
        }
    }

    LaunchedEffect(isSpeaking, isSynthesizing, isListening, isThinking, controller) {
        controller?.isSpeaking = isSpeaking || isSynthesizing
        controller?.isListening = isListening
        controller?.isThinking = isThinking || isSynthesizing
    }

    fun speakLucky(text: String, speakLanguage: AppLanguage = language, forceSpeak: Boolean = false) {
        if ((!forceSpeak && isMuted) || text.isBlank()) {
            if (!forceSpeak) voiceEngine.stop()
            return
        }
        voiceEngine.speakFast(text = text.take(1200), language = speakLanguage)
    }

    fun stopSpeaking() {
        voiceEngine.stop()
    }

    val openTrigger = controller?.pendingOpenCounter ?: 0
    LaunchedEffect(openTrigger) {
        if (controller != null && openTrigger > 0) {
            isMinimised = false
            isThinking = false
            isListening = false
            sheetAutoStartVoice = controller.pendingStartVoice
            sheetAutoPrompt = controller.pendingPrompt
            controller.pendingStartVoice = false
            controller.pendingPrompt = null
            isSheetOpen = true
        }
    }

    val orbState = when {
        isListening -> LuckyOrbState.LISTENING
        isSpeaking -> LuckyOrbState.SPEAKING
        isThinking -> LuckyOrbState.THINKING
        else -> LuckyOrbState.IDLE
    }

    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val maxW = constraints.maxWidth.toFloat()
        val maxH = constraints.maxHeight.toFloat()
        val bubbleW = with(density) { (if (isMinimised) 62.dp else 152.dp).toPx() }
        val bubbleH = with(density) { (if (isMinimised) 62.dp else 66.dp).toPx() }
        val marginPx = with(density) { 12.dp.toPx() }
        val minTopPx = statusBarTopPx + with(density) { 76.dp.toPx() }
        val bottomPadPx = navBarBottomPx + with(density) { (18 + bottomBarPaddingDp).dp.toPx() }
        val maxTopPx = (maxH - bubbleH - bottomPadPx).coerceAtLeast(minTopPx)
        val maxLeftPx = (maxW - bubbleW - marginPx).coerceAtLeast(marginPx)

        var offsetX by remember { mutableFloatStateOf(-1f) }
        var offsetY by remember { mutableFloatStateOf(-1f) }

        val resolvedX = if (offsetX < 0f) maxLeftPx
        else offsetX.coerceIn(marginPx, maxLeftPx)
        val resolvedY = if (offsetY < 0f) maxTopPx
        else offsetY.coerceIn(minTopPx, maxTopPx)

        content()

        if (showFloatingBubble) {
            val dragSlopPx = with(density) { 16.dp.toPx() }
            Surface(
                onClick = {
                    if (isMinimised) {
                        isMinimised = false
                    } else {
                        isThinking = false
                        isListening = false
                        sheetAutoStartVoice = false
                        sheetAutoPrompt = null
                        isSheetOpen = true
                    }
                },
                shape = if (isMinimised) CircleShape else RoundedCornerShape(30.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .offset { IntOffset(resolvedX.roundToInt(), resolvedY.roundToInt()) }
                    .pointerInput(maxW, maxH, isMinimised, minTopPx, maxTopPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var totalDragX = 0f
                            var totalDragY = 0f
                            var isDragging = false
                            val pointerId = down.id
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                if (!change.pressed) break
                                val delta = change.positionChange()
                                totalDragX += delta.x
                                totalDragY += delta.y
                                if (!isDragging && hypot(totalDragX, totalDragY) > dragSlopPx) {
                                    isDragging = true
                                }
                                if (isDragging) {
                                    // Consume only after intentional drag so normal taps always trigger onClick cleanly
                                    change.consume()
                                    val curX = if (offsetX < 0f) resolvedX else offsetX
                                    val curY = if (offsetY < 0f) resolvedY else offsetY
                                    offsetX = (curX + delta.x).coerceIn(marginPx, maxLeftPx)
                                    offsetY = (curY + delta.y).coerceIn(minTopPx, maxTopPx)
                                }
                            }
                        }
                    }
                    .testTag("lucky_floating_button")
            ) {
                if (isMinimised) {
                    Box(modifier = Modifier.size(60.dp), contentAlignment = Alignment.Center) {
                        LuckyOrb(state = orbState, size = 54.dp)
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 56.dp)
                            .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LuckyOrb(state = orbState, size = 50.dp)
                        Column {
                            Text(
                                text = "Lucky AI",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = when {
                                    isListening -> "Listening..."
                                    isSpeaking -> "Speaking..."
                                    isThinking -> "Replying..."
                                    else -> "Tap to ask"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }

    if (isSheetOpen) {
        BackHandler {
            stopSpeaking()
            isThinking = false
            isListening = false
            isSheetOpen = false
        }
        LuckyAssistantSheet(
            isSignedIn = isSignedIn,
            language = language,
            userRole = userRole,
            currentScreen = currentScreen,
            workers = workers,
            isMuted = isMuted,
            isSpeaking = isSpeaking,
            isListening = isListening,
            isThinking = isThinking,
            autoStartVoice = sheetAutoStartVoice,
            autoPrompt = sheetAutoPrompt,
            onConsumeAutoTriggers = {
                sheetAutoStartVoice = false
                sheetAutoPrompt = null
            },
            onListeningChange = { isListening = it },
            onThinkingChange = { isThinking = it },
            onToggleMute = {
                isMuted = !isMuted
                if (isMuted) stopSpeaking()
            },
            onMinimise = {
                stopSpeaking()
                isThinking = false
                isListening = false
                isSheetOpen = false
                isMinimised = true
            },
            onSpeak = { text, lang, force -> speakLucky(text, lang, forceSpeak = force) },
            onEnqueueSentence = { sentence, lang, isFirst ->
                if (!isMuted && sentence.isNotBlank()) {
                    voiceEngine.enqueueSentenceForStreaming(sentence, lang, isFirstSentence = isFirst)
                }
            },
            onStopSpeaking = { stopSpeaking() },
            onChangeLanguage = onChangeLanguage,
            onStreamLucky = { q, hist, summary, onDelta ->
                if (onStreamLucky != null) {
                    onStreamLucky(q, hist, summary, onDelta)
                } else {
                    defaultStreamer.streamLucky(
                        question = q,
                        history = hist,
                        languageCode = language.code,
                        userRole = userRole.name,
                        availableWorkersSummary = summary,
                        isSignedIn = isSignedIn,
                        currentScreen = currentScreen,
                        onDelta = onDelta
                    )
                }
            },
            onConfirmAndSendOffer = onConfirmAndSendOffer,
            attendanceWorkers = attendanceWorkers,
            attendanceSheets = attendanceSheets,
            selectedMonth = selectedMonth,
            onExecuteAttendanceAction = onExecuteAttendanceAction,
            onDismiss = {
                stopSpeaking()
                isThinking = false
                isListening = false
                isSheetOpen = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LuckyAssistantSheet(
    isSignedIn: Boolean,
    language: AppLanguage,
    userRole: UserRole,
    currentScreen: String,
    workers: List<LabourProfile>,
    attendanceWorkers: List<LabourProfile> = emptyList(),
    attendanceSheets: List<MonthlyAttendance> = emptyList(),
    selectedMonth: String = BharatConstants.currentYearMonth(),
    isMuted: Boolean,
    isSpeaking: Boolean,
    isListening: Boolean,
    isThinking: Boolean,
    autoStartVoice: Boolean,
    autoPrompt: String?,
    onConsumeAutoTriggers: () -> Unit,
    onListeningChange: (Boolean) -> Unit,
    onThinkingChange: (Boolean) -> Unit,
    onToggleMute: () -> Unit,
    onMinimise: () -> Unit,
    onSpeak: (String, AppLanguage, Boolean) -> Unit,
    onEnqueueSentence: (String, AppLanguage, Boolean) -> Unit,
    onStopSpeaking: () -> Unit,
    onChangeLanguage: (AppLanguage) -> Unit,
    onStreamLucky: suspend (
        question: String,
        history: List<Pair<String, String>>,
        workersSummary: String,
        onDelta: suspend (String) -> Unit
    ) -> Result<LuckyAiResponse>,
    onExecuteAttendanceAction: (LuckyPendingAttendanceAction) -> String = { "Saved." },
    onConfirmAndSendOffer: (DraftOfferRequest) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val greeting = remember(language) { LuckyVoiceLocale.greetingFor(language) }
    var currentSessionId by remember {
        mutableStateOf(LuckyChatSessionStore.getOrCreateActive(greeting).id)
    }
    val messages = remember {
        mutableStateListOf<LuckyChatMessage>().apply {
            addAll(LuckyChatSessionStore.getOrCreateActive(greeting).messages)
        }
    }

    LaunchedEffect(greeting) {
        LuckyChatSessionStore.refreshGreetingIfPristine(greeting)
        if (messages.size == 1 && messages[0].id.startsWith("greeting_")) {
            messages[0] = messages[0].copy(text = greeting)
        }
    }

    var showHistoryPanel by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var voiceHint by remember { mutableStateOf<String?>(null) }
    var copiedMessageId by remember { mutableStateOf<String?>(null) }
    var activeStreamJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun cancelActiveStreamAndSpeech() {
        activeStreamJob?.cancel()
        activeStreamJob = null
        onThinkingChange(false)
        onStopSpeaking()
    }

    LaunchedEffect(copiedMessageId) {
        if (copiedMessageId != null) {
            delay(1500L)
            copiedMessageId = null
        }
    }

    val workersSummary = remember(workers) {
        workers.take(15).joinToString("\n") { w ->
            "- ${w.fullName} | ${w.occupation} | ${w.village}, ${w.district}, ${w.state} | ₹${w.expectedDailyWage}/day | rating ${w.rating} | ${if (w.availableForWork) "Available" else "Busy"}"
        }
    }

    fun syncSessionStore() {
        LuckyChatSessionStore.updateSession(currentSessionId, messages.toList())
    }

    fun startNewChat() {
        cancelActiveStreamAndSpeech()
        val created = LuckyChatSessionStore.createNewSession(greeting)
        currentSessionId = created.id
        messages.clear()
        messages.addAll(created.messages)
        showHistoryPanel = false
        voiceHint = null
    }

    fun loadSession(sessionId: String) {
        cancelActiveStreamAndSpeech()
        val found = LuckyChatSessionStore.selectSession(sessionId) ?: return
        currentSessionId = found.id
        messages.clear()
        messages.addAll(found.messages)
        showHistoryPanel = false
    }

    fun buildHistoryForContext(excludeTailCount: Int = 0): List<Pair<String, String>> {
        val slice = if (excludeTailCount > 0 && messages.size > excludeTailCount) {
            messages.dropLast(excludeTailCount)
        } else {
            messages.toList()
        }
        return slice
            .filter { !it.isError && !it.isStreaming && it.text.isNotBlank() && !it.id.startsWith("greeting_") }
            .takeLast(AiHelpRepository.MAX_HISTORY_MESSAGES)
            .map { (if (it.fromUser) "user" else "assistant") to it.text }
    }

    fun streamReplyForPrompt(
        promptText: String,
        historyBeforePrompt: List<Pair<String, String>>,
        replaceAssistantIndex: Int? = null
    ) {
        if (promptText.isBlank()) return
        // Cancel any previous in-flight response so Lucky never feels frozen or unresponsive
        activeStreamJob?.cancel()
        onStopSpeaking()
        onThinkingChange(true)
        voiceHint = null

        val assistantMsgId = "a_${System.nanoTime()}"
        val placeholder = LuckyChatMessage(
            id = assistantMsgId,
            fromUser = false,
            text = "",
            isStreaming = true,
            promptForRetry = promptText
        )
        if (replaceAssistantIndex != null && replaceAssistantIndex in messages.indices) {
            messages[replaceAssistantIndex] = placeholder
        } else {
            messages.add(placeholder)
        }

        val job = scope.launch {
            val streamedBuf = StringBuilder()
            val pendingSpeechBuf = StringBuilder()
            var spokeFirstSentence = false
            try {
                val result = onStreamLucky(promptText, historyBeforePrompt, workersSummary) { delta ->
                    withContext(Dispatchers.Main.immediate) {
                        streamedBuf.append(delta)
                        pendingSpeechBuf.append(delta)
                        val (completedSentences, remainder) =
                            LuckyVoicePolicy.extractCompletedSentences(pendingSpeechBuf.toString())
                        if (completedSentences.isNotEmpty()) {
                            pendingSpeechBuf.clear()
                            pendingSpeechBuf.append(remainder)
                            completedSentences.forEach { sentence ->
                                onEnqueueSentence(sentence, language, !spokeFirstSentence)
                                spokeFirstSentence = true
                            }
                        }
                        val idx = messages.indexOfFirst { it.id == assistantMsgId }
                        if (idx >= 0) {
                            messages[idx] = messages[idx].copy(
                                text = streamedBuf.toString(),
                                isStreaming = true
                            )
                        }
                    }
                }

                val idx = messages.indexOfFirst { it.id == assistantMsgId }
                result.onSuccess { response ->
                    val switchedLang = response.changeLanguage?.let { code ->
                        AppLanguage.entries.firstOrNull { it.code.equals(code, ignoreCase = true) }
                    }
                    if (switchedLang != null) {
                        onChangeLanguage(switchedLang)
                    }
                    val finalText = response.replyText.ifBlank { streamedBuf.toString() }
                    if (idx >= 0) {
                        messages[idx] = messages[idx].copy(
                            text = finalText,
                            isStreaming = false,
                            isError = false,
                            errorKind = null,
                            draftOffer = if (userRole == UserRole.CONTRACTOR) response.draftOffer else null
                        )
                    }
                    syncSessionStore()
                    val tail = pendingSpeechBuf.toString().trim()
                    if (spokeFirstSentence) {
                        if (tail.length >= 2) {
                            onEnqueueSentence(tail, switchedLang ?: language, false)
                        }
                    } else {
                        onSpeak(finalText, switchedLang ?: language, false)
                    }
                }.onFailure { err ->
                    if (err is CancellationException) {
                        throw err
                    }
                    val detectedLang = AiHelpRepository.detectLanguageSwitchRequest(promptText)
                    if (detectedLang != null) {
                        val reply = AiHelpRepository.languageSwitchedReply(detectedLang)
                        val targetLang = AppLanguage.entries.firstOrNull {
                            it.code.equals(detectedLang, ignoreCase = true)
                        }
                        if (targetLang != null) onChangeLanguage(targetLang)
                        if (idx >= 0) {
                            messages[idx] = messages[idx].copy(
                                text = reply,
                                isStreaming = false,
                                isError = false,
                                errorKind = null
                            )
                        }
                        syncSessionStore()
                        onSpeak(reply, targetLang ?: language, false)
                    } else {
                        val classified = AiHelpRepository.classifyLuckyError(err)
                        if (idx >= 0) {
                            messages[idx] = messages[idx].copy(
                                text = classified.message,
                                isStreaming = false,
                                isError = true,
                                errorKind = classified.kind,
                                promptForRetry = promptText
                            )
                        }
                        syncSessionStore()
                    }
                }
            } catch (e: CancellationException) {
                val idx = messages.indexOfFirst { it.id == assistantMsgId }
                if (idx >= 0 && messages[idx].text.isBlank()) {
                    messages.removeAt(idx)
                } else if (idx >= 0) {
                    messages[idx] = messages[idx].copy(isStreaming = false)
                }
                syncSessionStore()
                throw e
            } catch (e: Exception) {
                val idx = messages.indexOfFirst { it.id == assistantMsgId }
                val classified = AiHelpRepository.classifyLuckyError(e)
                if (idx >= 0) {
                    messages[idx] = messages[idx].copy(
                        text = classified.message,
                        isStreaming = false,
                        isError = true,
                        errorKind = classified.kind,
                        promptForRetry = promptText
                    )
                }
                syncSessionStore()
            } finally {
                onThinkingChange(false)
                if (activeStreamJob === coroutineContext[kotlinx.coroutines.Job]) {
                    activeStreamJob = null
                }
            }
        }
        activeStreamJob = job
    }

    fun submitQuestion(raw: String, fromVoice: Boolean = false) {
        val clean = raw.trim()
        if (clean.isBlank()) return
        focusManager.clearFocus()
        cancelActiveStreamAndSpeech()
        val historyBefore = buildHistoryForContext()
        input = ""
        showHistoryPanel = false
        if (!fromVoice) voiceHint = null

        messages.add(
            LuckyChatMessage(
                id = "u_${System.nanoTime()}",
                fromUser = true,
                text = clean,
                heardFromVoice = fromVoice
            )
        )

        // Intercept attendance & monthly total commands deterministically with Confirm/Cancel & disambiguation
        val commandOutcome = LuckyCommandParser.parse(
            rawUtterance = clean,
            workers = attendanceWorkers.ifEmpty { workers },
            attendanceSheets = attendanceSheets,
            role = userRole,
            language = language,
            selectedMonth = selectedMonth
        )
        when (commandOutcome) {
            is LuckyCommandOutcome.InstantReply -> {
                messages.add(
                    LuckyChatMessage(
                        id = "a_${System.nanoTime()}",
                        fromUser = false,
                        text = commandOutcome.replyText
                    )
                )
                syncSessionStore()
                onSpeak(commandOutcome.replyText, language, false)
                return
            }
            is LuckyCommandOutcome.AskWhichWorker -> {
                messages.add(
                    LuckyChatMessage(
                        id = "a_${System.nanoTime()}",
                        fromUser = false,
                        text = commandOutcome.promptText,
                        disambiguationCandidates = commandOutcome.candidates,
                        disambiguationIntent = commandOutcome.templateAction
                    )
                )
                syncSessionStore()
                onSpeak(commandOutcome.promptText, language, false)
                return
            }
            is LuckyCommandOutcome.ConfirmAction -> {
                messages.add(
                    LuckyChatMessage(
                        id = "a_${System.nanoTime()}",
                        fromUser = false,
                        text = commandOutcome.promptText,
                        pendingAttendanceAction = commandOutcome.action
                    )
                )
                syncSessionStore()
                onSpeak(commandOutcome.promptText, language, false)
                return
            }
            LuckyCommandOutcome.NotACommand -> Unit
        }

        syncSessionStore()
        streamReplyForPrompt(clean, historyBefore)
    }

    fun regenerateAt(assistantIndex: Int) {
        if (assistantIndex !in messages.indices) return
        val msg = messages[assistantIndex]
        val prompt = msg.promptForRetry.ifBlank {
            messages.take(assistantIndex).lastOrNull { it.fromUser }?.text.orEmpty()
        }
        if (prompt.isBlank()) return
        val historyBefore = messages
            .take(assistantIndex)
            .dropLastWhile { it.fromUser && it.text == prompt }
            .filter { !it.isError && !it.isStreaming && !it.id.startsWith("greeting_") }
            .takeLast(AiHelpRepository.MAX_HISTORY_MESSAGES)
            .map { (if (it.fromUser) "user" else "assistant") to it.text }
        streamReplyForPrompt(prompt, historyBefore, replaceAssistantIndex = assistantIndex)
    }

    // Fallback system voice dialog if inline SpeechRecognizer is unavailable or hits a service/language error
    val systemVoiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        onListeningChange(false)
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                .orEmpty()
            if (spoken.isNotBlank()) {
                voiceHint = "Heard: \"$spoken\""
                submitQuestion(spoken, fromVoice = true)
            }
        }
    }

    fun launchSystemVoiceFallback() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, LuckyVoiceLocale.bcp47For(language))
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Lucky...")
        }
        runCatching {
            onListeningChange(true)
            systemVoiceLauncher.launch(intent)
        }.onFailure {
            onListeningChange(false)
            voiceHint = "Voice input isn't available on this device. You can type below."
        }
    }

    // Reliable SpeechRecognizer (same standard engine that works reliably on Home)
    val speechRecognizer = remember(context) { createReliableSpeechRecognizer(context) }
    DisposableEffect(speechRecognizer) {
        onDispose {
            activeStreamJob?.cancel()
            activeStreamJob = null
            runCatching { speechRecognizer?.destroy() }
            onListeningChange(false)
            onThinkingChange(false)
        }
    }

    fun startVoiceListening() {
        // Barge-in: stop active TTS AND cancel any in-flight streaming response immediately
        cancelActiveStreamAndSpeech()
        val sr = speechRecognizer
        if (sr == null) {
            launchSystemVoiceFallback()
            return
        }
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                onListeningChange(true)
                voiceHint = "Listening in ${language.nativeLabel}..."
            }
            override fun onBeginningOfSpeech() {
                cancelActiveStreamAndSpeech()
            }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { onListeningChange(false) }
            override fun onError(error: Int) {
                onListeningChange(false)
                val isServiceOrLangErr = error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                    error == SpeechRecognizer.ERROR_SERVER
                if (isServiceOrLangErr) {
                    launchSystemVoiceFallback()
                } else {
                    voiceHint = LuckyVoicePolicy.gentleRepeatPromptFor(language)
                }
            }
            override fun onResults(results: Bundle?) {
                onListeningChange(false)
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (spoken.isNotBlank()) {
                    voiceHint = "Heard: \"$spoken\""
                    submitQuestion(spoken, fromVoice = true)
                } else {
                    voiceHint = null
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (partial.isNotBlank()) {
                    input = partial
                    voiceHint = "Hearing: \"$partial\""
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, LuckyVoiceLocale.bcp47For(language))
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        runCatching { sr.startListening(intent) }.onFailure {
            onListeningChange(false)
            launchSystemVoiceFallback()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceListening()
        else voiceHint = "Allow microphone permission to talk to Lucky, or type below."
    }

    LaunchedEffect(autoStartVoice, autoPrompt) {
        if (autoStartVoice) {
            onConsumeAutoTriggers()
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) startVoiceListening()
            else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else if (!autoPrompt.isNullOrBlank()) {
            val p = autoPrompt
            onConsumeAutoTriggers()
            submitQuestion(p)
        }
    }

    val suggestionChips = remember(language, userRole, currentScreen) {
        LuckyVoiceLocale.suggestionsFor(userRole, currentScreen, language)
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .testTag("lucky_assistant_sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Bar: Lucky Orb + Context Subtitle + History + New Chat + Stop + Mute + Close
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    LuckyOrb(
                        state = when {
                            isListening -> LuckyOrbState.LISTENING
                            isSpeaking -> LuckyOrbState.SPEAKING
                            isThinking -> LuckyOrbState.THINKING
                            else -> LuckyOrbState.IDLE
                        },
                        size = 44.dp
                    )
                    Column {
                        Text(
                            text = "Lucky AI",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = when {
                                isListening -> "Listening in ${language.nativeLabel}..."
                                isThinking -> "Thinking & streaming..."
                                isSpeaking -> "Speaking..."
                                currentScreen.isNotBlank() -> "$currentScreen • ${language.nativeLabel}"
                                else -> "Ready to help • ${language.nativeLabel}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { showHistoryPanel = !showHistoryPanel },
                        modifier = Modifier.testTag("lucky_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "Chat history",
                            tint = if (showHistoryPanel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = { startNewChat() },
                        modifier = Modifier.testTag("lucky_new_chat_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AddComment,
                            contentDescription = "New chat",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (isSpeaking || isThinking || isListening) {
                        FilledTonalButton(
                            onClick = {
                                runCatching { speechRecognizer?.stopListening() }
                                onListeningChange(false)
                                cancelActiveStreamAndSpeech()
                                voiceHint = "Stopped."
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("lucky_stop_speaking_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.StopCircle,
                                contentDescription = "Stop Lucky",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Stop", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(
                        onClick = onToggleMute,
                        modifier = Modifier.testTag("lucky_mute_button")
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                            contentDescription = if (isMuted) "Unmute voice replies" else "Mute voice replies",
                            tint = if (isMuted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("lucky_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close Lucky")
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (showHistoryPanel) {
                val allSessions = LuckyChatSessionStore.allSessions()
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .testTag("lucky_history_panel")
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Chat History (${allSessions.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(
                                onClick = { startNewChat() },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("New Chat", fontWeight = FontWeight.Bold)
                            }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(allSessions, key = { it.id }) { session ->
                                val selected = session.id == currentSessionId
                                Surface(
                                    onClick = { loadSession(session.id) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = session.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (allSessions.size > 1) {
                                            IconButton(
                                                onClick = {
                                                    val next = LuckyChatSessionStore.deleteSession(session.id, greeting)
                                                    currentSessionId = next.id
                                                    messages.clear()
                                                    messages.addAll(next.messages)
                                                }
                                            ) {
                                                Icon(
                                                    Icons.Default.DeleteOutline,
                                                    contentDescription = "Delete chat",
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Role-aware & Page-aware Quick Suggestion Chips (always responsive)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                suggestionChips.forEachIndexed { idx, chip ->
                    AssistChip(
                        onClick = { submitQuestion(chip) },
                        label = { Text(chip, fontSize = 13.sp, maxLines = 1, fontWeight = FontWeight.Medium) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("lucky_suggestion_chip_$idx")
                    )
                }
            }

            // Messages List
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("lucky_sheet_messages"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(messages.size, key = { messages[it].id }) { index ->
                    val msg = messages[index]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.fromUser) Arrangement.End else Arrangement.Start
                    ) {
                        Surface(
                            shape = RoundedCornerShape(
                                topStart = 16.dp,
                                topEnd = 16.dp,
                                bottomStart = if (msg.fromUser) 16.dp else 4.dp,
                                bottomEnd = if (msg.fromUser) 4.dp else 16.dp
                            ),
                            color = when {
                                msg.fromUser -> MaterialTheme.colorScheme.primary
                                msg.isError -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
                            },
                            border = if (!msg.fromUser) BorderStroke(
                                1.dp,
                                if (msg.isError) MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                            ) else null,
                            modifier = Modifier.widthIn(max = 330.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (msg.fromUser) {
                                    if (msg.heardFromVoice) {
                                        Text(
                                            text = "Heard:",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        text = msg.text,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else if (msg.isStreaming && msg.text.isBlank()) {
                                    LuckyTypingIndicator(modifier = Modifier.testTag("lucky_typing_indicator"))
                                } else if (msg.isError) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = when (msg.errorKind) {
                                                LuckyErrorKind.OFFLINE -> Icons.Default.WifiOff
                                                LuckyErrorKind.TIMEOUT -> Icons.Default.HourglassEmpty
                                                LuckyErrorKind.RATE_LIMITED -> Icons.Default.Speed
                                                else -> Icons.Default.ErrorOutline
                                            },
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = msg.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                    Button(
                                        onClick = { regenerateAt(index) },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("lucky_retry_button")
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Retry", fontWeight = FontWeight.Bold)
                                    }
                                } else {
                                    LuckyMarkdownText(
                                        markdown = msg.text,
                                        textColor = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (msg.isStreaming) {
                                        LuckyTypingIndicator()
                                    }

                                    // Speak Again, Copy & Regenerate action bar on completed assistant replies
                                    if (!msg.isStreaming && !msg.id.startsWith("greeting_")) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(
                                                onClick = { onSpeak(msg.text, language, true) },
                                                modifier = Modifier.testTag("lucky_speak_message_$index")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.VolumeUp,
                                                    contentDescription = "Read reply aloud",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(msg.text))
                                                    copiedMessageId = msg.id
                                                },
                                                modifier = Modifier.testTag("lucky_copy_message_$index")
                                            ) {
                                                Icon(
                                                    imageVector = if (copiedMessageId == msg.id) Icons.Default.Check else Icons.Default.ContentCopy,
                                                    contentDescription = "Copy reply",
                                                    tint = if (copiedMessageId == msg.id) IndiaGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { regenerateAt(index) },
                                                modifier = Modifier.testTag("lucky_regenerate_message_$index")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Refresh,
                                                    contentDescription = "Regenerate reply",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }

                                    LuckyAttendanceCommandCards(
                                        msg = msg,
                                        onSelectWorker = { selectedWorker, intent ->
                                            messages[index] = msg.copy(disambiguationResolved = true)
                                            when (
                                                val resolved = LuckyCommandParser.resolveWorkerSelection(
                                                    worker = selectedWorker,
                                                    intent = intent,
                                                    attendanceSheets = attendanceSheets
                                                )
                                            ) {
                                                is LuckyCommandOutcome.InstantReply -> {
                                                    messages.add(
                                                        LuckyChatMessage(
                                                            id = "a_${System.nanoTime()}",
                                                            fromUser = false,
                                                            text = resolved.replyText
                                                        )
                                                    )
                                                    syncSessionStore()
                                                    onSpeak(resolved.replyText, language, false)
                                                }
                                                is LuckyCommandOutcome.ConfirmAction -> {
                                                    messages.add(
                                                        LuckyChatMessage(
                                                            id = "a_${System.nanoTime()}",
                                                            fromUser = false,
                                                            text = resolved.promptText,
                                                            pendingAttendanceAction = resolved.action
                                                        )
                                                    )
                                                    syncSessionStore()
                                                    onSpeak(resolved.promptText, language, false)
                                                }
                                                else -> Unit
                                            }
                                        },
                                        onConfirmAction = { pendingAction ->
                                            messages[index] = msg.copy(actionConfirmed = true)
                                            val doneReply = onExecuteAttendanceAction(pendingAction)
                                            messages.add(
                                                LuckyChatMessage(
                                                    id = "a_${System.nanoTime()}",
                                                    fromUser = false,
                                                    text = doneReply
                                                )
                                            )
                                            syncSessionStore()
                                            onSpeak(doneReply, language, false)
                                        },
                                        onCancelAction = {
                                            messages[index] = msg.copy(actionCancelled = true)
                                            val cancelReply = "Okay, cancelled. No attendance data was changed."
                                            messages.add(
                                                LuckyChatMessage(
                                                    id = "a_${System.nanoTime()}",
                                                    fromUser = false,
                                                    text = cancelReply
                                                )
                                            )
                                            syncSessionStore()
                                            onSpeak(cancelReply, language, false)
                                        }
                                    )

                                    // Draft Work Offer confirmation card for Contractors
                                    val draft = msg.draftOffer
                                    if (draft != null && !msg.offerConfirmed && !msg.offerCancelled) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                        ) {
                                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(
                                                    "Review Work Offer: ${draft.jobTitle}",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    "Worker: ${draft.workerName} • ₹${draft.offeredPay}/day • ${draft.generalPlace}",
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Button(
                                                        onClick = {
                                                            messages[index] = msg.copy(offerConfirmed = true)
                                                            onConfirmAndSendOffer(draft)
                                                        },
                                                        modifier = Modifier.weight(1f).height(48.dp)
                                                    ) {
                                                        Text("Confirm & Send", fontWeight = FontWeight.Bold)
                                                    }
                                                    OutlinedButton(
                                                        onClick = { messages[index] = msg.copy(offerCancelled = true) },
                                                        modifier = Modifier.weight(1f).height(48.dp)
                                                    ) {
                                                        Text("Cancel")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            voiceHint?.takeIf { it.isNotBlank() }?.let { hintText ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Comfortable Input Bar: Large Mic + Keyboard-Send Text Field + Large Send Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalIconButton(
                    onClick = {
                        if (isListening) {
                            runCatching { speechRecognizer?.stopListening() }
                            onListeningChange(false)
                            voiceHint = null
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) startVoiceListening()
                            else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (isListening) IndiaGreen else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (isListening) Color.White else MaterialTheme.colorScheme.primary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("lucky_voice_mic_button")
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Default.MicOff else Icons.Default.Mic,
                        contentDescription = if (isListening) "Stop voice input" else "Speak to Lucky",
                        modifier = Modifier.size(24.dp)
                    )
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(2000) },
                    placeholder = { Text("Ask Lucky anything...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitQuestion(input) }),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .testTag("lucky_chat_input")
                )

                FilledIconButton(
                    onClick = { submitQuestion(input) },
                    enabled = input.trim().isNotEmpty(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("lucky_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send message",
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}
