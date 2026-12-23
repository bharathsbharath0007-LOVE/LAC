package com.example.data

import com.example.firebase.FirebaseFunctionsGateway
import com.example.firebase.LuckyBackendHttpException
import com.example.util.AppLogger
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.LinkedHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

enum class LuckyErrorKind {
    OFFLINE,
    TIMEOUT,
    RATE_LIMITED,
    GENERAL
}

class LuckyAssistantException(
    val kind: LuckyErrorKind,
    override val message: String,
    cause: Throwable? = null
) : Exception(message, cause)

data class LuckyAiResponse(
    val replyText: String,
    val draftOffer: DraftOfferRequest? = null,
    val changeLanguage: String? = null,
    val suggestForwardToSupport: Boolean = false,
    val provider: String = "firebase_ai"
)

class AiHelpRepository {

    private data class CachedAnswer(
        val reply: String,
        val expiresAtMs: Long
    )

    private val responseCache = object : LinkedHashMap<String, CachedAnswer>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedAnswer>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    private fun createModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstructionText: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            temperature = 0.45f
            maxOutputTokens = 750
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(systemInstructionText) }
    )

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || "400" in msg || "403" in msg) return false
            return "429" in msg || "503" in msg || "504" in msg || "unavailable" in msg || "overloaded" in msg || "quota" in msg
        }
        return false
    }

    private fun buildSystemInstruction(
        languageCode: String,
        userRole: String,
        availableWorkersSummary: String,
        currentScreen: String = ""
    ): String {
        val langName = when (languageCode.lowercase()) {
            "hi" -> "Hindi"
            "ta" -> "Tamil"
            "te" -> "Telugu"
            "ml" -> "Malayalam"
            "kn" -> "Kannada"
            else -> "English"
        }
        return buildString {
            append(BharatConstants.LUCKY_SYSTEM_PROMPT)
            append("\nLanguage: Match user's language automatically (default: $langName). Start with a direct, clear first sentence suitable for voice playback. Keep answers concise, warm, and easy to understand.")
            append("\nCurrent role: $userRole.")
            if (currentScreen.isNotBlank()) {
                append("\nCurrent screen user is viewing: $currentScreen. If the user asks 'how does this page work' or asks for help here, explain how to use $currentScreen step-by-step for a $userRole user.")
            }
            append(
                "\nLAC guide: " +
                    "1) Attendance: Contractors mark Present/Half-Day/Absent/Overtime daily per hired worker, tap 'Mark All Present', or Undo changes; Labourers view their attendance. " +
                    "2) Calculator: Auto-computes monthly net pay = (present days × daily wage) + (half-days × wage/2) + (overtime hrs × rate) + bonus − advance − deductions, with PDF & WhatsApp slip export. " +
                    "3) Problems: Guests post work problems (phone & full address stay hidden until accepting a helper); Labourers and Contractors browse open problems and send offers to solve them. " +
                    "4) Hiring & Messages: Contractors browse Find Labour, send instant hire offers with push notifications, and chat in real time with Sending/Sent/Delivered/Seen status ticks and offline auto-retry; Labourers accept, reject, or reply instantly. " +
                    "5) Settings: Change language (English, Hindi, Telugu, Tamil, Malayalam, Kannada), Light/Dark theme, Reduce Motion, and Backup & Restore data. " +
                    "6) Payments: Direct Contractor-to-Labourer UPI wage payments and confirmation ledger. All roles (Contractor, Labourer, Guest) are 100% free and unlocked."
            )
            if (availableWorkersSummary.isNotBlank()) {
                append("\nAvailable workers (no phones):\n")
                append(availableWorkersSummary.take(900))
            }
        }
    }

    private fun getCachedResponse(cacheKey: String): String? = synchronized(responseCache) {
        val entry = responseCache[cacheKey] ?: return null
        if (System.currentTimeMillis() > entry.expiresAtMs) {
            responseCache.remove(cacheKey)
            return null
        }
        entry.reply
    }

    private fun putCachedResponse(cacheKey: String, reply: String) {
        if (reply.isBlank()) return
        synchronized(responseCache) {
            responseCache[cacheKey] = CachedAnswer(
                reply = reply,
                expiresAtMs = System.currentTimeMillis() + CACHE_TTL_MS
            )
        }
    }

    suspend fun getAiHelpAnswer(question: String, languageCode: String): Result<String> {
        return askLucky(
            question = question,
            languageCode = languageCode,
            userRole = "USER",
            availableWorkersSummary = ""
        ).map { it.replyText }
    }

    suspend fun askLucky(
        question: String,
        languageCode: String,
        userRole: String,
        availableWorkersSummary: String,
        history: List<Pair<String, String>> = emptyList(),
        isSignedIn: Boolean = true,
        currentScreen: String = ""
    ): Result<LuckyAiResponse> {
        return streamLucky(
            question = question,
            history = history,
            languageCode = languageCode,
            userRole = userRole,
            availableWorkersSummary = availableWorkersSummary,
            isSignedIn = isSignedIn,
            currentScreen = currentScreen,
            onDelta = {}
        )
    }

    /**
     * Ultra-fast streaming Lucky pipeline:
     * 1. Instant deterministic language-switch command.
     * 2. Instant built-in FAQ cache for common LAC app questions (attendance, calculator, hiring, messages, payments).
     * 3. In-memory LRU response cache for recently answered single-turn questions (<5ms).
     * 4. Direct Firebase AI Logic streaming on ultra-fast `gemini-3.5-flash-lite` (`ThinkingLevel.MINIMAL`)
     *    with automatic failover to `gemini-4-hydrogen` (`ThinkingLevel.LOW`) — starts showing & speaking tokens immediately.
     * 5. Backend Cloud Function SSE fallback (`askLuckyStream`) if Firebase AI is temporarily unavailable.
     */
    suspend fun streamLucky(
        question: String,
        history: List<Pair<String, String>>,
        languageCode: String,
        userRole: String,
        availableWorkersSummary: String,
        isSignedIn: Boolean = true,
        currentScreen: String = "",
        onDelta: suspend (String) -> Unit
    ): Result<LuckyAiResponse> {
        val cleanQuestion = question.trim()
        val requestedLangCode = detectLanguageSwitchRequest(cleanQuestion)
        if (requestedLangCode != null) {
            val reply = languageSwitchedReply(requestedLangCode)
            onDelta(reply)
            return Result.success(
                LuckyAiResponse(
                    replyText = reply,
                    changeLanguage = requestedLangCode,
                    provider = "local_command"
                )
            )
        }

        // Instant built-in FAQ match for core LAC app topics (attendance, calculator, hiring, messages, payments)
        val faqReply = matchInstantAppFaq(cleanQuestion, languageCode)
        if (faqReply != null) {
            onDelta(faqReply)
            return Result.success(
                LuckyAiResponse(
                    replyText = faqReply,
                    provider = "faq_cache"
                )
            )
        }

        // Fast LRU cache hit for repeated questions
        val normalizedKey = "${languageCode.lowercase()}|${userRole.uppercase()}|${currentScreen.lowercase()}|${normalizeCacheKey(cleanQuestion)}"
        if (history.isEmpty()) {
            val cached = getCachedResponse(normalizedKey)
            if (cached != null) {
                onDelta(cached)
                return Result.success(
                    LuckyAiResponse(
                        replyText = cached,
                        provider = "memory_cache"
                    )
                )
            }
        }

        val trimmedHistory = history.takeLast(MAX_HISTORY_MESSAGES)
        val systemPrompt = buildSystemInstruction(languageCode, userRole, availableWorkersSummary, currentScreen)
        val chatHistory = trimmedHistory.map { (role, text) ->
            content(role = if (role == "assistant") "model" else "user") {
                text(text.take(800))
            }
        }

        suspend fun streamWithModel(modelName: String, level: ThinkingLevel, timeoutMs: Long): String {
            val model = createModel(modelName, level, systemPrompt)
            val chat = model.startChat(history = chatHistory)
            val sb = StringBuilder()
            withTimeout(timeoutMs) {
                chat.sendMessageStream(cleanQuestion).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    if (piece.isNotEmpty()) {
                        sb.append(piece)
                        onDelta(piece)
                    }
                }
            }
            return sb.toString().trim()
        }

        // Primary path: direct ultra-low-latency Firebase AI Logic streaming (gemini-3.5-flash-lite)
        val firebaseResult = try {
            val answer = try {
                streamWithModel(FAST_PRIMARY_MODEL, ThinkingLevel.MINIMAL, PRIMARY_TIMEOUT_MS)
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                AppLogger.w(TAG, "Fast primary stream timed out; failing over to $FAILOVER_MODEL", e)
                streamWithModel(FAILOVER_MODEL, ThinkingLevel.LOW, FALLBACK_TIMEOUT_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isTransientFailure(e)) throw e
                AppLogger.w(TAG, "Fast primary stream transient error; failing over to $FAILOVER_MODEL", e)
                streamWithModel(FAILOVER_MODEL, ThinkingLevel.LOW, FALLBACK_TIMEOUT_MS)
            }
            if (answer.isNotBlank()) {
                if (history.isEmpty()) putCachedResponse(normalizedKey, answer)
                Result.success(LuckyAiResponse(replyText = answer, provider = "firebase_ai_fast"))
            } else {
                Result.failure(
                    LuckyAssistantException(
                        LuckyErrorKind.GENERAL,
                        "Lucky couldn't generate an answer this time. Please tap Retry."
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w(TAG, "Firebase AI fast stream failed (${e.message}); trying backend SSE fallback")
            Result.failure(e)
        }

        if (firebaseResult.isSuccess) {
            return firebaseResult
        }

        // Secondary fallback: Cloud Function SSE endpoint (if signed in and Firebase AI failed)
        if (isSignedIn) {
            val backendResult = FirebaseFunctionsGateway.streamLuckyBackendReply(
                message = cleanQuestion,
                history = trimmedHistory,
                languageCode = languageCode,
                onDelta = onDelta
            )
            if (backendResult.isSuccess) {
                val reply = backendResult.getOrThrow()
                if (history.isEmpty()) putCachedResponse(normalizedKey, reply)
                return Result.success(LuckyAiResponse(replyText = reply, provider = "backend_sse"))
            }
            val backendErr = backendResult.exceptionOrNull()
            if (backendErr is LuckyBackendHttpException && backendErr.statusCode == 429) {
                return Result.failure(
                    LuckyAssistantException(
                        kind = LuckyErrorKind.RATE_LIMITED,
                        message = backendErr.message.ifBlank {
                            "You've reached Lucky's rate limit for now. Please wait a bit and try again."
                        },
                        cause = backendErr
                    )
                )
            }
        }

        val err = firebaseResult.exceptionOrNull() ?: IllegalStateException("Lucky unavailable")
        AppLogger.e(TAG, "Lucky AI stream failed", err)
        return Result.failure(classifyLuckyError(err))
    }

    companion object {
        private const val TAG = "AiHelpRepository"
        const val MAX_HISTORY_MESSAGES = 8
        const val FAST_PRIMARY_MODEL = "gemini-3.5-flash-lite"
        const val FAILOVER_MODEL = "gemini-4-hydrogen"
        private const val PRIMARY_TIMEOUT_MS = 14_000L
        private const val FALLBACK_TIMEOUT_MS = 22_000L
        private const val MAX_CACHE_ENTRIES = 40
        private const val CACHE_TTL_MS = 30L * 60L * 1000L

        fun normalizeCacheKey(question: String): String =
            question.trim().lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), "").replace(Regex("\\s+"), " ")

        /**
         * Instant deterministic FAQ cache for common LAC
         * questions so core app help replies and speaks in < 20ms.
         * Only triggers for focused, short app-help questions so open-ended or custom questions
         * always go to the live streaming Gemini model.
         */
        fun matchInstantAppFaq(question: String, languageCode: String): String? {
            val q = normalizeCacheKey(question)
            if (q.length < 4 || q.length > 95) return null
            val lang = languageCode.lowercase()

            val isHowToAppQuery = listOf(
                "how", "what", "use", "work", "explain", "help", "guide", "lac", "app",
                "kaise", "kya", "batao", "ela", "enti", "cheppu",
                "कैसे", "क्या", "बताओ", "ఎలా", "ఏమిటి", "చెప్పు"
            ).any { it in q }
            if (!isHowToAppQuery) return null

            val mentionsAttendance = listOf("attendance", "present", "absent", "half day", "check in", "हाजिरी", "हाज़िरी", "హాజరు").any { it in q }
            val mentionsCalculator = listOf("calculator", "salary", "wage", "overtime", "slip", "हिसाब", "वेतन", "జీతం", "లెక్క").any { it in q }
            val mentionsHire = listOf("hire", "hiring", "find labour", "find labor", "find worker", "book labour", "हायर", "హైర్").any { it in q }
            val mentionsMessages = listOf("message", "chat", "reply", "notification", "delivered", "seen", "मैसेज", "సందేశం").any { it in q }
            val mentionsPayment = listOf("payment", "pay", "upi", "free", "subscription", "भुगतान", "చెల్లింపు").any { it in q }

            // Prioritize specific topic when clearly asked (e.g. "hire messages" -> messages, "pay via upi" -> payment)
            val hits = listOf(mentionsAttendance, mentionsCalculator, mentionsHire, mentionsMessages, mentionsPayment).count { it }
            if (hits == 0 || (hits > 1 && !(mentionsMessages && mentionsHire))) return null

            return when {
                mentionsAttendance -> when (lang) {
                    "hi" -> "LAC में हाज़िरी लगाना बहुत आसान है। Attendance टैब खोलें, अपना मज़दूर चुनें और रोज़ Present, Half-Day, Absent या Overtime टैप करें। मज़दूर खुद भी Self Check-In से अपनी हाज़िरी दर्ज कर सकते हैं।"
                    "te" -> "LAC లో హాజరు నమోదు చేయడం చాలా సులభం. Attendance ట్యాబ్ తెరిచి, కార్మికుడిని ఎంచుకుని, రోజూ Present, Half-Day, Absent లేదా Overtime నొక్కండి. కార్మికులు కూడా Self Check-In తో తమ హాజరు నమోదు చేసుకోవచ్చు."
                    else -> "To mark attendance in LAC, open the Attendance tab, pick a hired worker, and tap Present, Half-Day, Absent, or add Overtime hours. You can also ask Lucky by voice to mark attendance."
                }
                mentionsCalculator -> when (lang) {
                    "hi" -> "LAC का Salary Calculator अपने आप कुल वेतन जोड़ता है। Calculator टैब खोलें — यह Present दिन, Half-Day, Overtime, Bonus जोड़ता है और Advance व Deductions घटाकर Net Payable दिखाता है। आप एक टैप में PDF या WhatsApp स्लिप भी भेज सकते हैं।"
                    "te" -> "LAC Salary Calculator నెలవారీ జీతాన్ని ఆటోమేటిక్‌గా లెక్కిస్తుంది. Calculator ట్యాబ్ తెరిస్తే Present రోజులు, Half-Day, Overtime, Bonus కలిపి Advance మరియు Deductions తీసివేసి Net Payable చూపిస్తుంది. ఒకే ట్యాప్‌తో PDF లేదా WhatsApp స్లిప్ షేర్ చేయవచ్చు."
                    else -> "The LAC Salary Calculator automatically computes Net Payable from daily wage, Present days, Half-Days, Overtime, Bonus, Advances, and Deductions. Open the Calculator tab to review totals and share a PDF or WhatsApp salary slip in one tap."
                }
                mentionsMessages -> when (lang) {
                    "hi" -> "LAC में हर हायर रिक्वेस्ट के अंदर रियल-टाइम मैसेजिंग है। किसी भी रिक्वेस्ट पर Message दबाएँ — भेजते ही पुश नोटिफिकेशन जाता है और हर मैसेज पर Sending, Sent, Delivered व Seen स्टेटस दिखता है। इंटरनेट न होने पर मैसेज सुरक्षित क्यू में रहकर वापस ऑनलाइन होते ही अपने आप भेज दिया जाता है।"
                    "te" -> "LAC లో ప్రతి హైర్ రిక్వెస్ట్‌లో రియల్-టైమ్ మెసేజింగ్ ఉంది. ఏదైనా రిక్వెస్ట్‌లో Message నొక్కి వెంటనే చాట్ చేయండి — అవతలి వారికి పుష్ నోటిఫికేషన్ వస్తుంది మరియు Sending, Sent, Delivered, Seen స్టేటస్ కనిపిస్తుంది. నెట్‌వర్క్ లేకపోయినా ఆన్‌లైన్ రాగానే మెసేజ్ ఆటోమేటిక్‌గా వెళ్తుంది."
                    else -> "LAC includes real-time messaging on every hire request. Tap Message on any request to chat instantly with push notifications and live Sending, Sent, Delivered, and Seen ticks. If your internet drops, messages queue safely and retry automatically when you reconnect."
                }
                mentionsHire -> when (lang) {
                    "hi" -> "मज़दूर हायर करने के लिए Find Labour टैब खोलें, काम या शहर से खोजें और Hire दबाएँ। मज़दूर को तुरंत पुश नोटिफिकेशन मिलता है और वे एक टैप में Accept, Reject या मैसेज में जवाब दे सकते हैं। Contractor और Labour दोनों रोल बिल्कुल मुफ़्त हैं।"
                    "te" -> "కూలీలను హైర్ చేయడానికి Find Labour ట్యాబ్ తెరిచి, పని లేదా ప్రాంతం ప్రకారం వెతికి Hire నొక్కండి. కార్మికుడికి వెంటనే పుష్ నోటిఫికేషన్ వెళ్తుంది, వారు Accept, Reject లేదా చాట్‌లో వెంటనే రిప్లై ఇవ్వగలరు. Contractor మరియు Labour రోల్స్ పూర్తిగా ఉచితం."
                    else -> "To hire a labourer in LAC, open the Find Labour tab, filter by skill or area, and tap Hire. Your request is sent instantly with a push notification, and the labourer can Accept, Reject, or chat with you right away. All roles are 100% free."
                }
                mentionsPayment -> when (lang) {
                    "hi" -> "LAC ऐप में Contractor, Labourer और Guest सभी रोल 100% मुफ़्त हैं — कोई सब्सक्रिप्शन या लॉक नहीं है। मज़दूर की सैलरी देने के लिए Calculator या Payments से Pay via UPI चुनें; भुगतान सीधे आपके UPI ऐप से मज़दूर को जाता है और रिकॉर्ड सेव हो जाता है।"
                    "te" -> "LAC యాప్‌లో Contractor, Labourer మరియు Guest రోల్స్ అన్నీ 100% ఉచితం — ఎటువంటి సబ్‌స్క్రిప్షన్ లేదు. కార్మికులకు జీతం చెల్లించడానికి Calculator లేదా Payments నుండి Pay via UPI ఎంచుకోండి; చెల్లింపు నేరుగా మీ UPI యాప్ ద్వారా వెళ్లి రికార్డ్ సేవ్ అవుతుంది."
                    else -> "All roles in LAC (Contractor, Labourer, and Guest) are 100% free with no subscriptions. To pay worker wages, open Calculator or Payments and tap Pay via UPI — payment goes directly through your UPI app and updates the wage ledger."
                }
                else -> null
            }
        }

        fun classifyLuckyError(error: Throwable): LuckyAssistantException {
            if (error is LuckyAssistantException) return error
            val msg = error.message.orEmpty().lowercase()
            return when {
                error is UnknownHostException || error is ConnectException ||
                    "unable to resolve host" in msg || "offline" in msg || "network" in msg ->
                    LuckyAssistantException(
                        LuckyErrorKind.OFFLINE,
                        "You appear to be offline. Check your internet connection and tap Retry.",
                        error
                    )
                error is TimeoutCancellationException || error is SocketTimeoutException ||
                    error is RequestTimeoutException || "timeout" in msg || "timed out" in msg ->
                    LuckyAssistantException(
                        LuckyErrorKind.TIMEOUT,
                        "Lucky took too long to respond. Please tap Retry.",
                        error
                    )
                (error is LuckyBackendHttpException && error.statusCode == 429) ||
                    error is QuotaExceededException || "429" in msg || "rate limit" in msg ||
                    "too many" in msg || "quota" in msg ->
                    LuckyAssistantException(
                        LuckyErrorKind.RATE_LIMITED,
                        "Too many requests right now. Please wait a moment and try again.",
                        error
                    )
                else ->
                    LuckyAssistantException(
                        LuckyErrorKind.GENERAL,
                        "Something went wrong while contacting Lucky. Please tap Retry.",
                        error
                    )
            }
        }

        fun detectLanguageSwitchRequest(question: String): String? {
            val q = question.trim().lowercase()
            if (q.isBlank()) return null

            val hasSwitchIntent = listOf(
                "language", "lang", "switch", "change", "set", "speak", "talk", "use", "make it", "translate",
                "भाषा", "बदल", "हिंदी", "हिन्दी", "மொழி", "மாற்ற", "தமிழ", "భాష", "మార్చ", "తెలుగు",
                "ഭാഷ", "മാറ്റ", "മലയാളം", "ಭಾಷೆ", "ಬದಲ", "ಕನ್ನಡ"
            ).any { it in q }

            val targetCode = when {
                "hindi" in q || "हिन्दी" in q || "हिंदी" in q -> "hi"
                "tamil" in q || "தமிழ்" in q || "தமிழ" in q -> "ta"
                "telugu" in q || "తెలుగు" in q -> "te"
                "malayalam" in q || "മലയാളം" in q -> "ml"
                "kannada" in q || "ಕನ್ನಡ" in q -> "kn"
                "english" in q || "अंग्रेजी" in q || "ಆಂಗ್ಲ" in q -> "en"
                else -> null
            }

            if (targetCode == null) return null
            return if (hasSwitchIntent || q.split(Regex("\\s+")).size <= 3) targetCode else null
        }

        fun languageSwitchedReply(langCode: String): String = when (langCode.lowercase()) {
            "hi" -> "मैंने ऐप की भाषा हिंदी में बदल दी है। बताइए, मैं आपकी क्या मदद कर सकती हूँ?"
            "ta" -> "நான் செயலியின் மொழியை தமிழாக மாற்றிவிட்டேன். நான் உங்களுக்கு எப்படி உதவலாம்?"
            "te" -> "నేను యాప్ భాషను తెలుగులోకి మార్చాను. నేను మీకు ఎలా సహాయం చేయగలను?"
            "ml" -> "ഞാൻ ആപ്പിന്റെ ഭാഷ മലയാളത്തിലേക്ക് മാറ്റിയിട്ടുണ്ട്. എനിക്ക് നിങ്ങളെ എങ്ങനെ സഹായിക്കാം?"
            "kn" -> "ನಾನು ಆ್ಯಪ್ ಭಾಷೆಯನ್ನು ಕನ್ನಡಕ್ಕೆ ಬದಲಾಯಿಸಿದ್ದೇನೆ. ನಾನು ನಿಮಗೆ ಹೇಗೆ ಸಹಾಯ ಮಾಡಲಿ?"
            else -> "I have changed the app language to English. How may I help you?"
        }

        fun parseLuckyJson(raw: String): LuckyAiResponse {
            val cleaned = raw
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            return LuckyAiResponse(replyText = cleaned.ifBlank { "Hello! How can I help you today?" })
        }
    }
}
