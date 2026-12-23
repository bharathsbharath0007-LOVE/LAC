package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.data.*
import com.example.ui.components.*
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.*
import com.example.util.LuckyVoiceEngine
import com.example.util.LuckyVoicePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Clean, distraction-free PhonePe-style Home Screen.
 * Contains ONLY two things:
 * 1. The existing role-changing option (Labourer / Contractor / Guest)
 * 2. The AI assistant "Lucky" — big, prominent, comfortable, and immediately interactive
 */
@Composable
fun CleanHomeScreen(
    role: UserRole,
    language: AppLanguage = AppLanguage.EN,
    workers: List<LabourProfile> = emptyList(),
    attendanceWorkers: List<LabourProfile> = emptyList(),
    attendanceSheets: List<MonthlyAttendance> = emptyList(),
    selectedMonth: String = BharatConstants.currentYearMonth(),
    ownLabourProfile: LabourProfile? = null,
    hireRequests: List<HireRequest> = emptyList(),
    inFlightHireResponseIds: Set<String> = emptySet(),
    guestActiveProblemsCount: Int = 0,
    sharedVoiceEngine: LuckyVoiceEngine? = null,
    luckyController: LuckyController? = null,
    onSwitchRole: (UserRole) -> Unit,
    onUpdateSkillLevel: (SkillLevel) -> Unit = {},
    onAcceptHire: (String) -> Unit = {},
    onRejectHire: (String) -> Unit = {},
    onOpenHireChat: (HireRequest) -> Unit = {},
    onGuestPostProblemClick: () -> Unit = {},
    onGuestViewProblemsClick: () -> Unit = {},
    onAskLucky: suspend (question: String, workersSummary: String) -> Result<LuckyAiResponse>,
    onStreamLucky: (suspend (
        question: String,
        history: List<Pair<String, String>>,
        workersSummary: String,
        onDelta: suspend (String) -> Unit
    ) -> Result<LuckyAiResponse>)? = null,
    onExecuteAttendanceAction: (LuckyPendingAttendanceAction) -> String = { "Saved." },
    onChangeLanguage: (AppLanguage) -> Unit = {},
    onConfirmAndSendOffer: (DraftOfferRequest) -> Unit = {}
) {
    val c = MitrTheme.colors
    val s = LocalStrings.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    var input by remember { mutableStateOf("") }
    var isMuted by remember { mutableStateOf(false) }
    var isListening by remember { mutableStateOf(false) }
    var isThinking by remember { mutableStateOf(false) }
    var voiceStatusHint by remember { mutableStateOf<String?>(null) }

    val ownedEngine = remember(context, sharedVoiceEngine) {
        if (sharedVoiceEngine == null) LuckyVoiceEngine(context) else null
    }
    val voiceEngine = sharedVoiceEngine ?: ownedEngine ?: remember(context) { LuckyVoiceEngine(context) }
    DisposableEffect(ownedEngine) {
        onDispose { ownedEngine?.shutdown() }
    }

    val isSpeaking by voiceEngine.isSpeaking.collectAsState()
    val isSynthesizing by voiceEngine.isSynthesizing.collectAsState()

    LaunchedEffect(isSpeaking, isSynthesizing, isListening, isThinking, luckyController) {
        luckyController?.isSpeaking = isSpeaking || isSynthesizing
        luckyController?.isListening = isListening
        luckyController?.isThinking = isThinking || isSynthesizing
    }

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
    }

    // Keep Home Lucky thread synced whenever user chats with Lucky on another page
    val storeRevision = LuckyChatSessionStore.revision
    LaunchedEffect(storeRevision) {
        val active = LuckyChatSessionStore.getOrCreateActive(greeting)
        currentSessionId = active.id
        if (!isThinking && active.messages != messages.toList()) {
            messages.clear()
            messages.addAll(active.messages)
        }
    }

    fun syncSessionStore() {
        LuckyChatSessionStore.updateSession(currentSessionId, messages.toList())
    }

    val workersSummary = remember(workers) {
        workers.take(15).joinToString("\n") { w ->
            "- ${w.fullName} | ${w.occupation} | ${w.village}, ${w.district}, ${w.state} | ₹${w.expectedDailyWage}/day | rating ${w.rating} | ${if (w.availableForWork) "Available" else "Busy"}"
        }
    }

    var activeStreamJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun speakLuckyFast(text: String, speakLang: AppLanguage = language, forceSpeak: Boolean = false) {
        if ((!forceSpeak && isMuted) || text.isBlank()) {
            if (!forceSpeak) voiceEngine.stop()
            return
        }
        voiceEngine.speakFast(text = text.take(1200), language = speakLang)
    }

    fun buildHistory(): List<Pair<String, String>> = messages
        .filter { !it.isError && !it.isStreaming && it.text.isNotBlank() && !it.id.startsWith("greeting_") }
        .takeLast(AiHelpRepository.MAX_HISTORY_MESSAGES)
        .map { (if (it.fromUser) "user" else "assistant") to it.text }

    fun submitQuestion(raw: String, fromVoice: Boolean = false) {
        val clean = raw.trim()
        if (clean.isBlank()) return
        focusManager.clearFocus()
        activeStreamJob?.cancel()
        activeStreamJob = null
        voiceEngine.stop()
        val historyBefore = buildHistory()
        messages.add(
            LuckyChatMessage(
                id = "u_${System.nanoTime()}",
                fromUser = true,
                text = clean,
                heardFromVoice = fromVoice
            )
        )
        input = ""
        if (!fromVoice) voiceStatusHint = null

        // Intercept voice/text attendance & monthly total commands safely
        val outcome = LuckyCommandParser.parse(
            rawUtterance = clean,
            workers = attendanceWorkers.ifEmpty { workers },
            attendanceSheets = attendanceSheets,
            role = role,
            language = language,
            selectedMonth = selectedMonth
        )
        when (outcome) {
            is LuckyCommandOutcome.InstantReply -> {
                messages.add(
                    LuckyChatMessage(
                        id = "a_${System.nanoTime()}",
                        fromUser = false,
                        text = outcome.replyText
                    )
                )
                syncSessionStore()
                speakLuckyFast(outcome.replyText, language)
                return
            }
            is LuckyCommandOutcome.AskWhichWorker -> {
                messages.add(
                    LuckyChatMessage(
                        id = "a_${System.nanoTime()}",
                        fromUser = false,
                        text = outcome.promptText,
                        disambiguationCandidates = outcome.candidates,
                        disambiguationIntent = outcome.templateAction
                    )
                )
                syncSessionStore()
                speakLuckyFast(outcome.promptText, language)
                return
            }
            is LuckyCommandOutcome.ConfirmAction -> {
                messages.add(
                    LuckyChatMessage(
                        id = "a_${System.nanoTime()}",
                        fromUser = false,
                        text = outcome.promptText,
                        pendingAttendanceAction = outcome.action
                    )
                )
                syncSessionStore()
                speakLuckyFast(outcome.promptText, language)
                return
            }
            LuckyCommandOutcome.NotACommand -> Unit
        }

        val assistantMsgId = "a_${System.nanoTime()}"
        messages.add(
            LuckyChatMessage(
                id = assistantMsgId,
                fromUser = false,
                text = "",
                isStreaming = true,
                promptForRetry = clean
            )
        )
        syncSessionStore()
        isThinking = true

        val job = scope.launch {
            val streamedBuf = StringBuilder()
            val pendingSpeechBuf = StringBuilder()
            var spokeFirstSentence = false

            try {
                val result = if (onStreamLucky != null) {
                    onStreamLucky(clean, historyBefore, workersSummary) { delta ->
                        withContext(Dispatchers.Main.immediate) {
                            streamedBuf.append(delta)
                            pendingSpeechBuf.append(delta)
                            if (!isMuted) {
                                val (completedSentences, remainder) =
                                    LuckyVoicePolicy.extractCompletedSentences(pendingSpeechBuf.toString())
                                if (completedSentences.isNotEmpty()) {
                                    pendingSpeechBuf.clear()
                                    pendingSpeechBuf.append(remainder)
                                    completedSentences.forEach { sentence ->
                                        voiceEngine.enqueueSentenceForStreaming(
                                            sentence = sentence,
                                            language = language,
                                            isFirstSentence = !spokeFirstSentence
                                        )
                                        spokeFirstSentence = true
                                    }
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
                } else {
                    onAskLucky(clean, workersSummary)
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
                            draftOffer = if (role == UserRole.CONTRACTOR) response.draftOffer else null
                        )
                    }
                    syncSessionStore()
                    if (!isMuted) {
                        val tail = pendingSpeechBuf.toString().trim()
                        if (spokeFirstSentence) {
                            if (tail.length >= 2) {
                                voiceEngine.enqueueSentenceForStreaming(
                                    sentence = tail,
                                    language = switchedLang ?: language,
                                    isFirstSentence = false
                                )
                            }
                        } else {
                            speakLuckyFast(finalText, switchedLang ?: language)
                        }
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    val detectedLang = AiHelpRepository.detectLanguageSwitchRequest(clean)
                    if (detectedLang != null) {
                        val reply = AiHelpRepository.languageSwitchedReply(detectedLang)
                        AppLanguage.entries.firstOrNull { it.code.equals(detectedLang, ignoreCase = true) }
                            ?.let(onChangeLanguage)
                        if (idx >= 0) {
                            messages[idx] = messages[idx].copy(text = reply, isStreaming = false, isError = false)
                        }
                        syncSessionStore()
                        speakLuckyFast(reply, AppLanguage.entries.firstOrNull { it.code == detectedLang } ?: language)
                    } else {
                        val classified = AiHelpRepository.classifyLuckyError(err)
                        if (idx >= 0) {
                            messages[idx] = messages[idx].copy(
                                text = classified.message,
                                isStreaming = false,
                                isError = true,
                                errorKind = classified.kind,
                                promptForRetry = clean
                            )
                        }
                        syncSessionStore()
                    }
                }
            } catch (e: CancellationException) {
                val idx = messages.indexOfFirst { it.id == assistantMsgId }
                if (idx >= 0 && messages[idx].text.isBlank()) messages.removeAt(idx)
                else if (idx >= 0) messages[idx] = messages[idx].copy(isStreaming = false)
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
                        promptForRetry = clean
                    )
                }
                syncSessionStore()
            } finally {
                isThinking = false
                if (activeStreamJob === coroutineContext[kotlinx.coroutines.Job]) {
                    activeStreamJob = null
                }
            }
        }
        activeStreamJob = job
    }

    val systemVoiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isListening = false
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                .orEmpty()
            if (spoken.isNotBlank()) {
                voiceStatusHint = "Heard: \"$spoken\""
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
            isListening = true
            systemVoiceLauncher.launch(intent)
        }.onFailure {
            isListening = false
            voiceStatusHint = "Voice input isn't available on this device. Please type below."
        }
    }

    val speechRecognizer = remember(context) { createReliableSpeechRecognizer(context) }
    DisposableEffect(speechRecognizer) {
        onDispose {
            activeStreamJob?.cancel()
            activeStreamJob = null
            runCatching { speechRecognizer?.destroy() }
            isListening = false
            isThinking = false
        }
    }

    fun startVoiceListening() {
        voiceEngine.stop()
        val sr = speechRecognizer
        if (sr == null) {
            launchSystemVoiceFallback()
            return
        }
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                voiceStatusHint = "Listening in ${language.nativeLabel}..."
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { isListening = false }
            override fun onError(error: Int) {
                isListening = false
                val isServiceOrLangErr = error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                    error == SpeechRecognizer.ERROR_SERVER
                if (isServiceOrLangErr) {
                    launchSystemVoiceFallback()
                } else {
                    voiceStatusHint = LuckyVoicePolicy.gentleRepeatPromptFor(language)
                }
            }
            override fun onResults(results: Bundle?) {
                isListening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (spoken.isNotBlank()) {
                    voiceStatusHint = "Heard: \"$spoken\""
                    submitQuestion(spoken, fromVoice = true)
                } else {
                    voiceStatusHint = null
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (partial.isNotBlank()) {
                    input = partial
                    voiceStatusHint = "Hearing: \"$partial\""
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
            isListening = false
            launchSystemVoiceFallback()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceListening()
        else voiceStatusHint = "Allow microphone permission to talk to Lucky."
    }

    val orbState = when {
        isListening -> LuckyOrbState.LISTENING
        isSpeaking -> LuckyOrbState.SPEAKING
        isThinking -> LuckyOrbState.THINKING
        else -> LuckyOrbState.IDLE
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.canvas)
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("clean_home_screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. ROLE SWITCHER CARD
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.border),
            shadowElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("home_role_switcher_card")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = s.switchRole,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val roleOptions = listOf(
                        Triple(UserRole.LABOUR, s.roleLabour, Icons.Default.Engineering),
                        Triple(UserRole.CONTRACTOR, s.roleContractor, Icons.Default.BusinessCenter),
                        Triple(UserRole.GUEST, s.roleGuest, Icons.Default.Person)
                    )
                    roleOptions.forEach { (r, label, icon) ->
                        val selected = role == r
                        Surface(
                            onClick = { onSwitchRole(r) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) c.brandPrimary else c.surfaceVariant,
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) c.brandPrimary else c.border
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("role_switch_${r.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    tint = if (selected) c.onBrandPrimary else c.brandPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) c.onBrandPrimary else c.textPrimary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // One-tap Skill Level migration prompt for existing labourers whose skillLevel is unselected
        if (role == UserRole.LABOUR && ownLabourProfile != null && !ownLabourProfile.sampleRecord &&
            ownLabourProfile.skillLevelEnum == SkillLevel.UNSPECIFIED
        ) {
            SkillLevelMigrationPromptCard(
                isSaving = false,
                onSelectSkillLevel = onUpdateSkillLevel
            )
        }

        // 1B. GUEST HOME QUICK POST CARD (Requirement 2: post problem on Guest Home tab)
        if (role == UserRole.GUEST) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.brandPrimary.copy(alpha = 0.3f)),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("guest_home_post_problem_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Need Help with Work?",
                                style = MaterialTheme.typography.titleMedium,
                                color = c.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Post title, details, area & date. Your phone & address stay hidden until you accept a helper.",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.textSecondary
                            )
                        }
                        if (guestActiveProblemsCount > 0) {
                            TextButton(
                                onClick = onGuestViewProblemsClick,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("guest_home_view_problems_button")
                            ) {
                                Text(
                                    text = "My Posts ($guestActiveProblemsCount)",
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.brandPrimary
                                )
                            }
                        }
                    }
                    Button(
                        onClick = onGuestPostProblemClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.brandPrimary,
                            contentColor = c.onBrandPrimary
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("guest_home_post_problem_button")
                    ) {
                        Icon(Icons.Default.AddCircleOutline, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Post a Problem", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 1C. REAL-TIME HIRING & MESSAGES STRIP (Contractor <-> Labourer instant requests & chat)
        val activeHires = remember(hireRequests) {
            hireRequests
                .filter { it.statusEnum == HireStatus.PENDING || it.statusEnum == HireStatus.ACCEPTED }
                .take(6)
        }
        if (role != UserRole.GUEST && activeHires.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.brandPrimary.copy(alpha = 0.25f)),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_hire_messages_strip")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Chat,
                                contentDescription = null,
                                tint = c.brandPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (role == UserRole.LABOUR) "Hire Requests & Messages" else "Active Hiring & Messages",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = c.textPrimary
                            )
                        }
                        StatusPill(
                            text = "${activeHires.size} Active",
                            color = c.brandPrimary,
                            bgColor = c.brandPrimary.copy(alpha = 0.12f)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        activeHires.forEach { hr ->
                            val isPendingLabour = role == UserRole.LABOUR && hr.statusEnum == HireStatus.PENDING
                            val inFlight = hr.id in inFlightHireResponseIds
                            val counterpart = if (role == UserRole.LABOUR) {
                                hr.contractorName.ifBlank { "Contractor" }
                            } else {
                                hr.labourName.ifBlank { "Labourer" }
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = c.surfaceVariant,
                                border = BorderStroke(
                                    1.dp,
                                    if (isPendingLabour) SaffronPrimary else c.border
                                ),
                                modifier = Modifier
                                    .widthIn(min = 240.dp, max = 290.dp)
                                    .testTag("home_hire_card_${hr.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = counterpart,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = c.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${hr.jobTitle.ifBlank { "Site Work" }} • ${BharatConstants.formatInr(hr.offeredDailyWage)}/day",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = c.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        StatusPill(
                                            text = if (hr.statusEnum == HireStatus.ACCEPTED) s.accepted else s.pending,
                                            color = if (hr.statusEnum == HireStatus.ACCEPTED) IndiaGreenDark else SaffronDark,
                                            bgColor = if (hr.statusEnum == HireStatus.ACCEPTED) IndiaGreenLight else SaffronLight
                                        )
                                    }

                                    if (hr.lastMessageText.isNotBlank()) {
                                        Text(
                                            text = "💬 ${hr.lastMessageText}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = c.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (isPendingLabour) {
                                            Button(
                                                onClick = { onAcceptHire(hr.id) },
                                                enabled = !inFlight,
                                                colors = ButtonDefaults.buttonColors(containerColor = IndiaGreen, contentColor = Color.White),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("home_accept_hire_${hr.id}")
                                            ) {
                                                Text(s.accept, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                            }
                                            OutlinedButton(
                                                onClick = { onRejectHire(hr.id) },
                                                enabled = !inFlight,
                                                border = BorderStroke(1.dp, AbsentRed),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("home_reject_hire_${hr.id}")
                                            ) {
                                                Text(s.reject, fontSize = 12.sp, color = AbsentRed, fontWeight = FontWeight.Bold, maxLines = 1)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { onOpenHireChat(hr) },
                                            border = BorderStroke(1.dp, c.brandPrimary),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .then(if (!isPendingLabour) Modifier.fillMaxWidth() else Modifier)
                                                .heightIn(min = 48.dp)
                                                .testTag("home_chat_hire_${hr.id}")
                                        ) {
                                            Icon(Icons.Default.Chat, contentDescription = "Open chat", tint = c.brandPrimary, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Chat", fontSize = 12.sp, color = c.brandPrimary, fontWeight = FontWeight.Bold, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. BIG, PROMINENT LUCKY AI ASSISTANT CARD
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.surface,
            border = BorderStroke(1.2.dp, c.brandPrimary.copy(alpha = 0.28f)),
            shadowElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("home_lucky_card")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Prominent Purple Header Band with Large Lucky Avatar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(c.headerStart, c.headerEnd)
                            )
                        )
                        .padding(horizontal = 16.dp, vertical = 16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                LuckyOrb(state = orbState, size = 66.dp)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Lucky",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = c.headerText,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = when {
                                        isListening -> "Listening in ${language.nativeLabel}..."
                                        isSpeaking -> "Speaking..."
                                        isThinking -> "Thinking..."
                                        else -> "Your AI Assistant • ${language.nativeLabel}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.headerSubtext,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (isSpeaking || isThinking || isListening) {
                                FilledTonalButton(
                                    onClick = {
                                        runCatching { speechRecognizer?.stopListening() }
                                        isListening = false
                                        activeStreamJob?.cancel()
                                        activeStreamJob = null
                                        isThinking = false
                                        voiceEngine.stop()
                                        voiceStatusHint = "Stopped."
                                    },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("home_lucky_stop_speaking_button")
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
                                onClick = {
                                    isMuted = !isMuted
                                    if (isMuted) voiceEngine.stop()
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("home_lucky_mute_button")
                            ) {
                                Icon(
                                    imageVector = if (isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                    contentDescription = if (isMuted) "Unmute Lucky voice" else "Mute Lucky voice",
                                    tint = c.headerText
                                )
                            }
                        }
                    }
                }

                // Comfortable, Spacious Readable Chat Thread
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .testTag("home_lucky_messages"),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = if (msg.fromUser) Alignment.End else Alignment.Start
                        ) {
                            Surface(
                                shape = RoundedCornerShape(
                                    topStart = 16.dp,
                                    topEnd = 16.dp,
                                    bottomStart = if (msg.fromUser) 16.dp else 4.dp,
                                    bottomEnd = if (msg.fromUser) 4.dp else 16.dp
                                ),
                                color = if (msg.fromUser) c.brandPrimary else c.surfaceVariant,
                                modifier = Modifier.widthIn(max = 310.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (msg.fromUser) {
                                        if (msg.heardFromVoice) {
                                            Text(
                                                text = "Heard:",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = c.onBrandPrimary.copy(alpha = 0.85f),
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Text(
                                            text = msg.text,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = c.onBrandPrimary
                                        )
                                    } else if (msg.isStreaming && msg.text.isBlank()) {
                                        LuckyTypingIndicator(modifier = Modifier.testTag("home_lucky_typing_indicator"))
                                    } else {
                                        LuckyMarkdownText(
                                            markdown = msg.text,
                                            textColor = if (msg.isError) MaterialTheme.colorScheme.error else c.textPrimary
                                        )
                                        if (msg.isStreaming) {
                                            LuckyTypingIndicator()
                                        }
                                        if (msg.isError && msg.promptForRetry.isNotBlank()) {
                                            Button(
                                                onClick = { submitQuestion(msg.promptForRetry) },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("home_lucky_retry_button")
                                            ) {
                                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Retry", fontWeight = FontWeight.Bold)
                                            }
                                        } else if (!msg.isStreaming && !msg.id.startsWith("greeting_")) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.End
                                            ) {
                                                IconButton(
                                                    onClick = { speakLuckyFast(msg.text, language, forceSpeak = true) },
                                                    modifier = Modifier.testTag("home_lucky_speak_reply")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.VolumeUp,
                                                        contentDescription = "Read reply aloud",
                                                        tint = c.brandPrimary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                        LuckyAttendanceCommandCards(
                                            msg = msg,
                                            onSelectWorker = { selectedWorker, intent ->
                                                val idx = messages.indexOfFirst { it.id == msg.id }
                                                if (idx >= 0) messages[idx] = msg.copy(disambiguationResolved = true)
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
                                                        speakLuckyFast(resolved.replyText, language)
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
                                                        speakLuckyFast(resolved.promptText, language)
                                                    }
                                                    else -> Unit
                                                }
                                            },
                                            onConfirmAction = { pendingAction ->
                                                val idx = messages.indexOfFirst { it.id == msg.id }
                                                if (idx >= 0) messages[idx] = msg.copy(actionConfirmed = true)
                                                val doneReply = onExecuteAttendanceAction(pendingAction)
                                                messages.add(
                                                    LuckyChatMessage(
                                                        id = "a_${System.nanoTime()}",
                                                        fromUser = false,
                                                        text = doneReply
                                                    )
                                                )
                                                syncSessionStore()
                                                speakLuckyFast(doneReply, language)
                                            },
                                            onCancelAction = {
                                                val idx = messages.indexOfFirst { it.id == msg.id }
                                                if (idx >= 0) messages[idx] = msg.copy(actionCancelled = true)
                                                val cancelReply = "Okay, cancelled. No attendance data was changed."
                                                messages.add(
                                                    LuckyChatMessage(
                                                        id = "a_${System.nanoTime()}",
                                                        fromUser = false,
                                                        text = cancelReply
                                                    )
                                                )
                                                syncSessionStore()
                                                speakLuckyFast(cancelReply, language)
                                            }
                                        )
                                    }

                                    if (msg.draftOffer != null) {
                                        val draft = msg.draftOffer
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = c.surface,
                                            border = BorderStroke(1.dp, c.brandPrimary.copy(alpha = 0.35f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "Confirm Work Offer",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = c.brandPrimary,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                if (draft.workerName.isNotBlank()) {
                                                    Text("Worker: ${draft.workerName}", style = MaterialTheme.typography.bodySmall, color = c.textPrimary)
                                                }
                                                Text("Job: ${draft.jobTitle}", style = MaterialTheme.typography.bodySmall, color = c.textPrimary)
                                                Text(
                                                    "Date: ${draft.workDate} • ${BharatConstants.formatInr(draft.offeredPay)}/day",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = c.textSecondary
                                                )
                                                when {
                                                    msg.offerConfirmed -> StatusPill("Offer Sent", c.onSuccessContainer, c.successContainer)
                                                    msg.offerCancelled -> StatusPill("Cancelled", c.textSecondary, c.surfaceVariant)
                                                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        Button(
                                                            onClick = {
                                                                val idx = messages.indexOfFirst { it.id == msg.id }
                                                                if (idx >= 0) messages[idx] = msg.copy(offerConfirmed = true)
                                                                onConfirmAndSendOffer(draft)
                                                            },
                                                            colors = ButtonDefaults.buttonColors(
                                                                containerColor = c.brandPrimary,
                                                                contentColor = c.onBrandPrimary
                                                            ),
                                                            shape = RoundedCornerShape(12.dp),
                                                            modifier = Modifier.weight(1f).height(48.dp)
                                                        ) {
                                                            Text("Send Offer", fontWeight = FontWeight.SemiBold)
                                                        }
                                                        OutlinedButton(
                                                            onClick = {
                                                                val idx = messages.indexOfFirst { it.id == msg.id }
                                                                if (idx >= 0) messages[idx] = msg.copy(offerCancelled = true)
                                                            },
                                                            shape = RoundedCornerShape(12.dp),
                                                            modifier = Modifier.height(48.dp)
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

                // Instant 1-tap LAC quick-help chips (answered from instant cache + voice)
                val quickPrompts = remember {
                    listOf(
                        "Attendance?" to "How do I mark attendance?",
                        "Calculator?" to "How does the salary calculator work?",
                        "Hire Labour?" to "How do I hire labourers?",
                        "Messages?" to "How do hire messages work?",
                        "Payments?" to "How do UPI payments work?"
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickPrompts.forEach { (label, prompt) ->
                        AssistChip(
                            onClick = { submitQuestion(prompt) },
                            label = { Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }

                voiceStatusHint?.takeIf { it.isNotBlank() }?.let { hintText ->
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.brandPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                HorizontalDivider(color = c.divider)

                // Big, Comfortable Chat Input Bar + Voice Mic + Send Button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            if (isListening) {
                                runCatching { speechRecognizer?.stopListening() }
                                isListening = false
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
                            containerColor = if (isListening) c.success else c.accentContainer,
                            contentColor = if (isListening) Color.White else c.brandPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("home_lucky_mic_button")
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = if (isListening) "Stop voice input" else "Speak to Lucky",
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = {
                            Text(
                                text = "Ask Lucky anything...",
                                style = MaterialTheme.typography.bodyLarge,
                                color = c.inputPlaceholder
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.inputText),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = mitrTextFieldColors(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitQuestion(input) }),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 54.dp)
                            .testTag("home_lucky_input")
                    )

                    FilledIconButton(
                        onClick = { submitQuestion(input) },
                        enabled = input.isNotBlank() && !isThinking,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = c.brandPrimary,
                            contentColor = c.onBrandPrimary,
                            disabledContainerColor = c.surfaceVariant,
                            disabledContentColor = c.textMuted
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("home_lucky_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send message to Lucky",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

