package com.example.data

import com.example.ui.i18n.AppLanguage
import com.example.util.AttendanceSheetEngine
import java.util.Calendar
import java.util.Locale
import kotlin.math.min

/**
 * Deterministic voice & text command parser for Lucky.
 *
 * Understands attendance and monthly total commands in English, Hindi/Hinglish, Telugu/Tenglish,
 * Tamil, Kannada, and Malayalam — such as:
 * - "Mark Ravi present today"
 * - "Ravi half day yesterday"
 * - "Mark Suresh absent on 15"
 * - "Clear Ravi attendance today" / "Delete Ravi attendance yesterday"
 * - "Mark all present today"
 * - "Show Ravi's total this month" / "Ravi salary this month"
 *
 * Safety rules:
 * - Read-only queries (Show total/salary) return an immediate answer.
 * - Any write or delete command returns a [LuckyPendingAttendanceAction] that MUST be confirmed
 *   by the user before changing data.
 * - If a worker name matches multiple workers or is unclear, returns [LuckyWorkerDisambiguation]
 *   so Lucky asks "Which worker did you mean?" with tappable worker choices.
 */
sealed interface LuckyCommandOutcome {
    /** Not an attendance/wage command — forward to general Lucky AI chat. */
    data object NotACommand : LuckyCommandOutcome

    /** Read-only query answered immediately from live attendance sheets. */
    data class InstantReply(
        val replyText: String
    ) : LuckyCommandOutcome

    /** Worker name was ambiguous or unclear — ask the user which worker they meant. */
    data class AskWhichWorker(
        val promptText: String,
        val candidates: List<LabourProfile>,
        val templateAction: LuckyCommandIntent
    ) : LuckyCommandOutcome

    /** Data-changing or deleting command — requires explicit Confirm/Cancel before executing. */
    data class ConfirmAction(
        val promptText: String,
        val action: LuckyPendingAttendanceAction
    ) : LuckyCommandOutcome
}

sealed interface LuckyCommandIntent {
    data class MarkWorkerDay(
        val yearMonth: String,
        val dayKey: String,
        val status: AttendanceStatus?, // null = clear/delete attendance for that day
        val overtimeHours: Double = 0.0
    ) : LuckyCommandIntent

    data class ShowWorkerMonthlyTotal(
        val yearMonth: String
    ) : LuckyCommandIntent
}

data class LuckyPendingAttendanceAction(
    val id: String = "act_${System.nanoTime()}",
    val isMarkAll: Boolean = false,
    val isDeleteOrClear: Boolean = false,
    val worker: LabourProfile? = null,
    val workersForMarkAll: List<LabourProfile> = emptyList(),
    val yearMonth: String,
    val dayKey: String,
    val newStatus: AttendanceStatus?, // null = clear/delete day
    val overtimeHours: Double = 0.0
) {
    val displayDate: String
        get() = BharatConstants.formatDisplayDate(yearMonth, dayKey)

    val actionTitle: String
        get() = when {
            isMarkAll -> "Mark all ${workersForMarkAll.size} workers Present"
            isDeleteOrClear || newStatus == null -> "Clear attendance for ${worker?.fullName.orEmpty()}"
            else -> "Mark ${worker?.fullName.orEmpty()} as ${newStatus.displayLabel}"
        }
}

sealed interface WorkerMatchResult {
    data class Matched(val worker: LabourProfile) : WorkerMatchResult
    data class Ambiguous(val query: String, val candidates: List<LabourProfile>) : WorkerMatchResult
    data class Unclear(val query: String, val suggestions: List<LabourProfile>) : WorkerMatchResult
}

object LuckyCommandParser {

    private val presentWords = listOf(
        "present", "hazir", "haazir", "hajir", "hajar", "हाज़िर", "हाजिर", "आया", "आये",
        "హాజరు", "వచ్చాడు", "வருகை", "വന്നു", "ഹാജർ", "ಹಾಜರು", "ಹಾಜರಾಗಿದ್ದಾರೆ"
    )
    private val halfDayWords = listOf(
        "half day", "half-day", "halfday", "aadha din", "adha din", "आधा दिन",
        "సగం రోజు", "అర రోజు", "அரை நாள்", "അര ദിവസം", "ಅರ್ಧ ದಿನ"
    )
    private val absentWords = listOf(
        "absent", "nahi aaya", "nahin aaya", "gair hazir", "gair-hazir", "गैर-हाज़िर", "अनुपस्थित", "नहीं आया",
        "గైర్హాజరు", "రాలేదు", "வரவில்லை", "വന്നില്ല", "അവധി", "ಗೈರು", "ಬಂದಿಲ್ಲ"
    )
    private val leaveWords = listOf(
        "leave", "chutti", "chhutti", "holiday", "छुट्टी", "సెలవు", "விடுமுறை", "ರಜೆ"
    )
    private val deleteOrClearWords = listOf(
        "delete", "remove", "clear", "erase", "unmark", "hatao", "hata do", "mita do",
        "हटाओ", "हटा दो", "मिटा दो", "తొలగించు", "నీకు", "நீக்கு", "മായ്ക്കുക", "ತೆಗೆದುಹಾಕು"
    )
    private val markAllPhrases = listOf(
        "mark all present", "all present", "everyone present", "sabko present", "sab present",
        "सभी को हाज़िर", "सबको हाज़िर", "అందరూ హాజరు", "అందరినీ హాజరు", "அனைவரும் வருகை",
        "എല്ലാവരും ഹാജർ", "ಎಲ್ಲರೂ ಹಾಜರು"
    )
    private val totalQueryWords = listOf(
        "total", "salary", "wage", "wages", "hisab", "hisaab", "summary", "how many days",
        "kitne din", "kitna paisa", "kitna bana", "monthly", "earning", "earnings", "report",
        "हिसाब", "वेतन", "कुल दिन", "कितने दिन", "మొత్తం", "జీతం", "లెక్క", "எத்தனை நாள்", "சம்பளம்",
        "ആകെ", "ശമ്പളം", "ಒಟ್ಟು", "ಸಂಬಳ"
    )
    private val yesterdayWords = listOf(
        "yesterday", "kal", "beeta kal", "कल", "నిన్న", "ninna", "நேற்று", "netru", "ഇന്നലെ", "ನಿನ್ನೆ"
    )
    private val todayWords = listOf(
        "today", "aaj", "आज", "ఈరోజు", "eroju", "இன்று", "ഇന്ന്", "ಇಂದು"
    )
    private val lastMonthWords = listOf(
        "last month", "previous month", "pichle mahine", "पिछले महीने", "గత నెల", "கடந்த மாதம்", "കഴിഞ്ഞ മാസം", "ಕಳೆದ ತಿಂಗಳು"
    )

    private val stopWords = setOf(
        "mark", "make", "set", "put", "add", "update", "change", "edit", "save",
        "show", "tell", "check", "get", "give", "see", "view", "what", "is", "are",
        "how", "many", "days", "did", "work", "worked", "for", "of", "the", "to", "as",
        "on", "in", "at", "this", "month", "last", "previous", "today", "yesterday",
        "attendance", "present", "absent", "half", "day", "halfday", "leave", "holiday",
        "total", "salary", "wage", "wages", "summary", "hisab", "hisaab", "report",
        "delete", "remove", "clear", "erase", "unmark", "please", "lucky", "karo", "kar",
        "do", "ko", "ka", "ki", "ke", "aaj", "kal", "me", "mein", "pe", "par", "all",
        "workers", "worker", "labour", "labourer", "overtime", "ot", "hours", "hour", "hrs", "hr",
        "earning", "earnings", "kitne", "kitna", "din", "bana", "paisa", "monthly", "my"
    )

    fun parse(
        rawUtterance: String,
        workers: List<LabourProfile>,
        attendanceSheets: List<MonthlyAttendance>,
        role: UserRole,
        language: AppLanguage,
        selectedMonth: String = BharatConstants.currentYearMonth(),
        nowCalendar: Calendar = Calendar.getInstance()
    ): LuckyCommandOutcome {
        val clean = rawUtterance.trim()
        if (clean.isBlank()) return LuckyCommandOutcome.NotACommand
        val lower = clean.lowercase(Locale.ROOT)

        // 1. Detect "Mark all present" command
        if (markAllPhrases.any { lower.contains(it) }) {
            if (role != UserRole.CONTRACTOR) {
                return LuckyCommandOutcome.InstantReply(
                    "Switch to Contractor mode to mark attendance for your team."
                )
            }
            if (workers.isEmpty()) {
                return LuckyCommandOutcome.InstantReply(
                    "No hired workers are ready for attendance yet. Once a labourer accepts your hire request, you can mark everyone present in one tap."
                )
            }
            val (ym, dk) = resolveDate(lower, selectedMonth, nowCalendar)
            val action = LuckyPendingAttendanceAction(
                isMarkAll = true,
                workersForMarkAll = workers,
                yearMonth = ym,
                dayKey = dk,
                newStatus = AttendanceStatus.PRESENT
            )
            return LuckyCommandOutcome.ConfirmAction(
                promptText = "Please confirm: mark all ${workers.size} workers Present for ${action.displayDate}?",
                action = action
            )
        }

        // 2. Detect read-only monthly total / wage query
        val hasTotalCue = totalQueryWords.any { lower.contains(it) }
        val hasStatusCue = detectStatusOrClear(lower) != StatusCue.NONE
        if (hasTotalCue && !hasStatusCue) {
            val targetMonth = resolveQueryMonth(lower, selectedMonth, nowCalendar)
            val intent = LuckyCommandIntent.ShowWorkerMonthlyTotal(targetMonth)
            if (workers.isEmpty()) {
                return LuckyCommandOutcome.InstantReply(
                    "There are no workers with attendance sheets yet for ${BharatConstants.formatMonthLabel(targetMonth)}."
                )
            }
            return when (val match = matchWorker(clean, workers)) {
                is WorkerMatchResult.Matched -> {
                    LuckyCommandOutcome.InstantReply(
                        buildMonthlyTotalReply(match.worker, targetMonth, attendanceSheets)
                    )
                }
                is WorkerMatchResult.Ambiguous -> {
                    LuckyCommandOutcome.AskWhichWorker(
                        promptText = "I found ${match.candidates.size} workers matching \"${match.query}\". Which worker did you mean?",
                        candidates = match.candidates,
                        templateAction = intent
                    )
                }
                is WorkerMatchResult.Unclear -> {
                    // Only intercept if utterance mentions attendance/worker/month/person name
                    val hasPersonOrAttendanceWord = lower.contains("month") ||
                        lower.contains("attendance") ||
                        lower.contains("salary") ||
                        lower.contains("total") ||
                        lower.contains("days") ||
                        lower.contains("hisab") ||
                        lower.contains("वेतन") ||
                        lower.contains("జీతం")
                    if (!hasPersonOrAttendanceWord || workers.isEmpty()) {
                        LuckyCommandOutcome.NotACommand
                    } else if (workers.size == 1 && match.query.isBlank()) {
                        LuckyCommandOutcome.InstantReply(
                            buildMonthlyTotalReply(workers.first(), targetMonth, attendanceSheets)
                        )
                    } else {
                        val hint = if (match.query.isNotBlank()) {
                            "I couldn't clearly match \"${match.query}\". Which worker did you mean?"
                        } else {
                            "Which worker's total for ${BharatConstants.formatMonthLabel(targetMonth)} should I show?"
                        }
                        LuckyCommandOutcome.AskWhichWorker(
                            promptText = hint,
                            candidates = match.suggestions.take(6),
                            templateAction = intent
                        )
                    }
                }
            }
        }

        // 3. Detect attendance mark / edit / clear command
        val cue = detectStatusOrClear(lower)
        if (cue != StatusCue.NONE) {
            // Avoid hijacking general "how do I mark attendance?" help questions
            if (isGeneralHowToQuestion(lower)) return LuckyCommandOutcome.NotACommand

            if (role != UserRole.CONTRACTOR) {
                return LuckyCommandOutcome.InstantReply(
                    "Switch to Contractor mode to mark or change worker attendance."
                )
            }
            if (workers.isEmpty()) {
                return LuckyCommandOutcome.InstantReply(
                    "No workers have accepted your hire offer yet. Hire a labourer first to mark their attendance."
                )
            }
            val (ym, dk) = resolveDate(lower, selectedMonth, nowCalendar)
            val otHours = extractOvertimeHours(lower)
            val statusValue: AttendanceStatus? = when (cue) {
                StatusCue.PRESENT -> AttendanceStatus.PRESENT
                StatusCue.HALF_DAY -> AttendanceStatus.HALF_DAY
                StatusCue.ABSENT -> AttendanceStatus.ABSENT
                StatusCue.LEAVE -> AttendanceStatus.LEAVE
                StatusCue.CLEAR -> null
                StatusCue.NONE -> null
            }
            val intent = LuckyCommandIntent.MarkWorkerDay(
                yearMonth = ym,
                dayKey = dk,
                status = statusValue,
                overtimeHours = otHours
            )
            return when (val match = matchWorker(clean, workers)) {
                is WorkerMatchResult.Matched -> {
                    buildConfirmationForWorker(match.worker, intent)
                }
                is WorkerMatchResult.Ambiguous -> {
                    LuckyCommandOutcome.AskWhichWorker(
                        promptText = "I heard \"${match.query}\", which matches multiple workers. Please pick the worker:",
                        candidates = match.candidates,
                        templateAction = intent
                    )
                }
                is WorkerMatchResult.Unclear -> {
                    val prompt = if (match.query.isNotBlank()) {
                        "I couldn't find a worker named \"${match.query}\". Which worker did you mean?"
                    } else {
                        "Which worker should I update for ${BharatConstants.formatDisplayDate(ym, dk)}?"
                    }
                    LuckyCommandOutcome.AskWhichWorker(
                        promptText = prompt,
                        candidates = match.suggestions.take(6),
                        templateAction = intent
                    )
                }
            }
        }

        return LuckyCommandOutcome.NotACommand
    }

    /**
     * Resolves a user's tap on a disambiguated worker chip into either an instant total reply
     * or a ConfirmAction card.
     */
    fun resolveWorkerSelection(
        worker: LabourProfile,
        intent: LuckyCommandIntent,
        attendanceSheets: List<MonthlyAttendance>
    ): LuckyCommandOutcome = when (intent) {
        is LuckyCommandIntent.ShowWorkerMonthlyTotal -> {
            LuckyCommandOutcome.InstantReply(
                buildMonthlyTotalReply(worker, intent.yearMonth, attendanceSheets)
            )
        }
        is LuckyCommandIntent.MarkWorkerDay -> {
            buildConfirmationForWorker(worker, intent)
        }
    }

    fun buildConfirmationForWorker(
        worker: LabourProfile,
        intent: LuckyCommandIntent.MarkWorkerDay
    ): LuckyCommandOutcome.ConfirmAction {
        val action = LuckyPendingAttendanceAction(
            isMarkAll = false,
            isDeleteOrClear = intent.status == null,
            worker = worker,
            yearMonth = intent.yearMonth,
            dayKey = intent.dayKey,
            newStatus = intent.status,
            overtimeHours = intent.overtimeHours
        )
        val otNote = if (intent.overtimeHours > 0.0) " with ${formatHours(intent.overtimeHours)} overtime" else ""
        val prompt = if (action.isDeleteOrClear || intent.status == null) {
            "Please confirm: clear attendance for ${worker.fullName} on ${action.displayDate}?"
        } else {
            "Please confirm: mark ${worker.fullName} as ${intent.status.displayLabel}$otNote for ${action.displayDate}?"
        }
        return LuckyCommandOutcome.ConfirmAction(promptText = prompt, action = action)
    }

    fun buildMonthlyTotalReply(
        worker: LabourProfile,
        yearMonth: String,
        attendanceSheets: List<MonthlyAttendance>
    ): String {
        val sheet = AttendanceSheetEngine.deduplicateSheets(attendanceSheets)
            .firstOrNull { it.labourId == worker.id && it.yearMonth == yearMonth }
        val monthLabel = BharatConstants.formatMonthLabel(yearMonth)
        if (sheet == null || sheet.dayStatuses.isEmpty()) {
            return "${worker.fullName} has no attendance marked yet for $monthLabel."
        }
        val wage = sheet.dailyWage.takeIf { it >= 100 } ?: worker.expectedDailyWage.coerceAtLeast(100)
        val estimatedWage = BharatConstants.calculateNetPayable(
            dailyWage = wage,
            daysPresent = sheet.presentCount,
            halfDays = sheet.halfDayCount,
            overtimeHours = sheet.totalOvertimeHours,
            overtimeRate = sheet.overtimeRate,
            bonus = 0,
            advance = 0,
            deductions = 0
        )
        val effDays = if (sheet.effectiveDays % 1.0 == 0.0) {
            "${sheet.effectiveDays.toInt()}"
        } else {
            String.format(Locale.US, "%.1f", sheet.effectiveDays)
        }
        val otPart = if (sheet.totalOvertimeHours > 0.0) {
            ", Overtime: ${formatHours(sheet.totalOvertimeHours)}"
        } else {
            ""
        }
        return "${worker.fullName} ($monthLabel): $effDays effective days " +
            "(${sheet.presentCount} Present, ${sheet.halfDayCount} Half-Day, ${sheet.absentCount} Absent$otPart). " +
            "Estimated wage at ${BharatConstants.formatInr(wage)}/day: ${BharatConstants.formatInr(estimatedWage)}."
    }

    private enum class StatusCue { NONE, PRESENT, HALF_DAY, ABSENT, LEAVE, CLEAR }

    private fun detectStatusOrClear(lower: String): StatusCue {
        // Check half-day BEFORE present/day so "half day" isn't shadowed
        if (halfDayWords.any { lower.contains(it) }) return StatusCue.HALF_DAY
        if (deleteOrClearWords.any { lower.contains(it) } &&
            (lower.contains("attendance") || lower.contains("today") || lower.contains("yesterday") ||
                lower.contains("day") || Regex("\\b\\d{1,2}\\b").containsMatchIn(lower))
        ) {
            return StatusCue.CLEAR
        }
        if (absentWords.any { lower.contains(it) }) return StatusCue.ABSENT
        if (leaveWords.any { lower.contains(it) }) return StatusCue.LEAVE
        if (presentWords.any { lower.contains(it) }) return StatusCue.PRESENT
        return StatusCue.NONE
    }

    private fun isGeneralHowToQuestion(lower: String): Boolean {
        val prefixes = listOf("how do i", "how to", "how can i", "what is", "explain", "kaise", "कैसे", "ఎలా")
        return prefixes.any { lower.startsWith(it) || lower.contains("how do i ") || lower.contains("how to ") }
    }

    private fun resolveQueryMonth(
        lower: String,
        selectedMonth: String,
        nowCalendar: Calendar
    ): String {
        if (lastMonthWords.any { lower.contains(it) }) {
            val cal = (nowCalendar.clone() as Calendar).apply {
                set(Calendar.DAY_OF_MONTH, 1)
                add(Calendar.MONTH, -1)
            }
            return BharatConstants.currentYearMonth(cal)
        }
        if (lower.contains("this month") || lower.contains("is mahine") || lower.contains("इस महीने") || lower.contains("ఈ నెల")) {
            return BharatConstants.currentYearMonth(nowCalendar)
        }
        return selectedMonth.ifBlank { BharatConstants.currentYearMonth(nowCalendar) }
    }

    internal fun resolveDate(
        lower: String,
        selectedMonth: String,
        nowCalendar: Calendar
    ): Pair<String, String> {
        if (yesterdayWords.any { lower.contains(it) }) {
            return BharatConstants.offsetDateFromToday(-1, nowCalendar)
        }
        if (todayWords.any { lower.contains(it) }) {
            return BharatConstants.offsetDateFromToday(0, nowCalendar)
        }
        // Explicit day number: "on 15", "date 5", "15th"
        val dayMatch = Regex("(?:on|date|tarikh|tareekh)?\\s*(\\d{1,2})(?:st|nd|rd|th)?\\b").find(lower)
        val explicitDay = dayMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (explicitDay != null && explicitDay in 1..31) {
            val month = selectedMonth.ifBlank { BharatConstants.currentYearMonth(nowCalendar) }
            val clamped = AttendanceSheetEngine.clampDayKey(month, explicitDay.toString())
            return month to clamped
        }
        return BharatConstants.offsetDateFromToday(0, nowCalendar)
    }

    private fun extractOvertimeHours(lower: String): Double {
        val match = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:hours?|hrs?|hr|ghante|घंटे|గంటలు)\\s*(?:overtime|ot)?").find(lower)
            ?: Regex("(?:overtime|ot)\\s*(\\d+(?:\\.\\d+)?)").find(lower)
        val parsed = match?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        return parsed.coerceIn(0.0, 12.0)
    }

    internal fun matchWorker(rawUtterance: String, workers: List<LabourProfile>): WorkerMatchResult {
        if (workers.isEmpty()) return WorkerMatchResult.Unclear("", emptyList())
        val normalizedUtterance = normalizeText(rawUtterance)
        val utteranceTokens = normalizedUtterance.split(" ").filter { it.isNotBlank() }

        // 1. Direct full-name substring match (highest confidence)
        val fullNameMatches = workers.filter { w ->
            val normName = normalizeText(w.fullName)
            normName.length >= 2 && Regex("\\b${Regex.escape(normName)}\\b").containsMatchIn(normalizedUtterance)
        }
        if (fullNameMatches.size == 1) return WorkerMatchResult.Matched(fullNameMatches.first())
        if (fullNameMatches.size > 1) {
            return WorkerMatchResult.Ambiguous(fullNameMatches.first().fullName, fullNameMatches)
        }

        // 2. First-name / token match against non-stopword tokens in utterance
        val candidateWords = utteranceTokens.filter { tok ->
            tok.length >= 2 && tok !in stopWords && !tok.all { it.isDigit() }
        }

        if (candidateWords.isNotEmpty()) {
            val exactTokenMatches = workers.filter { w ->
                val nameParts = normalizeText(w.fullName).split(" ").filter { it.length >= 2 }
                candidateWords.any { word ->
                    nameParts.any { part -> part == word || part.startsWith(word) && word.length >= 3 }
                }
            }
            if (exactTokenMatches.size == 1) return WorkerMatchResult.Matched(exactTokenMatches.first())
            if (exactTokenMatches.size > 1) {
                val matchedTerm = candidateWords.firstOrNull { word ->
                    exactTokenMatches.any { normalizeText(it.fullName).contains(word) }
                } ?: candidateWords.joinToString(" ")
                return WorkerMatchResult.Ambiguous(matchedTerm, exactTokenMatches)
            }

            // 3. Fuzzy match (handles speech-to-text typos like "Rabi" -> "Ravi")
            val fuzzyScored = workers.mapNotNull { w ->
                val nameParts = normalizeText(w.fullName).split(" ").filter { it.length >= 3 }
                val bestDist = candidateWords.minOfOrNull { word ->
                    if (word.length < 3) Int.MAX_VALUE
                    else nameParts.minOfOrNull { part -> levenshtein(word, part) } ?: Int.MAX_VALUE
                } ?: Int.MAX_VALUE
                if (bestDist <= 1) w to bestDist else null
            }.sortedBy { it.second }

            if (fuzzyScored.size == 1) return WorkerMatchResult.Matched(fuzzyScored.first().first)
            if (fuzzyScored.size > 1) {
                return WorkerMatchResult.Ambiguous(candidateWords.first(), fuzzyScored.map { it.first })
            }
        }

        return WorkerMatchResult.Unclear(
            query = candidateWords.joinToString(" "),
            suggestions = workers
        )
    }

    private fun normalizeText(input: String): String =
        input.lowercase(Locale.ROOT)
            .replace("'s", "")
            .replace("’s", "")
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }

    private fun formatHours(hours: Double): String =
        if (hours % 1.0 == 0.0) "${hours.toInt()}h" else String.format(Locale.US, "%.1fh", hours)
}
