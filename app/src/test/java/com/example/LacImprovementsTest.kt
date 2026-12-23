package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.stringsFor
import com.example.util.AttendanceLocalCache
import com.example.util.AttendanceSheetEngine
import com.example.util.BackupRestoreManager
import com.example.util.LuckyVoicePolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

/**
 * Comprehensive Robolectric & JVM tests verifying:
 * 1) Calendar attendance exact-date saving, clamping, deduplication, edit-in-place, Undo/Clear, and SharedPreferences restart persistence
 * 2) Lucky voice attendance commands (EN/HI/TE), worker disambiguation, monthly total query, and confirmation gating
 * 3) Lucky 0.95x speaking speed policy
 * 4) LAC-only app name across all 6 languages
 * 5) Backup & Restore JSON export/import round-trip and validation
 * 6) Salary calculation accuracy (including odd daily wages and fractional OT)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LacImprovementsTest {

    @Test
    fun `calendar attendance saves exact date edits without duplicates and survives restart`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val month = "2026-02"
        val dayKey = AttendanceSheetEngine.validateDayKey(month, "14")
        assertEquals("14", dayKey)
        assertNull(AttendanceSheetEngine.validateDayKey("2026-02", "30"))

        // Switching from Mar 31 -> Feb must clamp cleanly to Feb 28 (non-leap) or Feb 29 (leap)
        assertEquals("28", AttendanceSheetEngine.clampDayKey("2026-02", "31"))
        assertEquals("29", AttendanceSheetEngine.clampDayKey("2024-02", "31"))
        assertEquals("30", AttendanceSheetEngine.clampDayKey("2026-04", "31"))

        val baseSheet = MonthlyAttendance(
            id = BharatConstants.canonicalAttendanceDocId("c1", "w1", month),
            labourId = "w1",
            labourName = "Ravi Kumar",
            contractorId = "c1",
            yearMonth = month,
            dailyWage = 800,
            overtimeRate = 125
        )

        // Mark Feb 14 PRESENT with 2.0h OT
        val afterPresent = AttendanceSheetEngine.applyDayMutation(
            sheet = baseSheet,
            dayKey = "14",
            newStatus = AttendanceStatus.PRESENT,
            newOvertimeHours = 2.0
        )
        assertEquals(1, afterPresent.presentCount)
        assertEquals(0, afterPresent.halfDayCount)
        assertEquals(2.0, afterPresent.totalOvertimeHours, 0.001)
        assertEquals(AttendanceStatus.PRESENT.name, afterPresent.dayStatuses["14"])

        // Edit the SAME date Feb 14 to HALF_DAY (must NOT create duplicate entry or double count)
        val afterEdit = AttendanceSheetEngine.applyDayMutation(
            sheet = afterPresent,
            dayKey = "14",
            newStatus = AttendanceStatus.HALF_DAY,
            newOvertimeHours = 0.0
        )
        assertEquals(0, afterEdit.presentCount)
        assertEquals(1, afterEdit.halfDayCount)
        assertEquals(1, afterEdit.dayStatuses.size)
        assertEquals(0.0, afterEdit.totalOvertimeHours, 0.001)

        // Clear / Undo back to unmarked removes the day key completely
        val afterClear = AttendanceSheetEngine.applyDayMutation(
            sheet = afterEdit,
            dayKey = "14",
            newStatus = null,
            newOvertimeHours = 0.0
        )
        assertEquals(0, afterClear.presentCount)
        assertEquals(0, afterClear.halfDayCount)
        assertFalse(afterClear.dayStatuses.containsKey("14"))
        assertFalse(afterClear.dayOvertime.containsKey("14"))

        // Local SharedPreferences cache survives creating a fresh instance (simulated app restart)
        val cacheWriter = AttendanceLocalCache(context)
        cacheWriter.saveSheets("c1", listOf(afterPresent))
        val cacheAfterRestart = AttendanceLocalCache(context)
        val restored = cacheAfterRestart.loadSheets("c1")
        assertEquals(1, restored.size)
        assertEquals(afterPresent.id, restored.first().id)
        assertEquals(afterPresent.dayStatuses, restored.first().dayStatuses)
        assertEquals(afterPresent.dayOvertime, restored.first().dayOvertime)
        assertEquals(800, restored.first().dailyWage)
    }

    @Test
    fun `deduplicateSheets merges duplicate documents without losing marked dates`() {
        val older = MonthlyAttendance(
            id = "legacy_dup_1",
            labourId = "w1",
            labourName = "Ravi",
            contractorId = "c1",
            yearMonth = "2026-03",
            dayStatuses = mapOf("01" to "PRESENT", "02" to "PRESENT"),
            dailyWage = 750,
            updatedAt = Timestamp(1000L, 0)
        )
        val newer = MonthlyAttendance(
            id = "c1_w1_2026-03",
            labourId = "w1",
            labourName = "Ravi",
            contractorId = "c1",
            yearMonth = "2026-03",
            dayStatuses = mapOf("02" to "HALF_DAY", "03" to "PRESENT"),
            dailyWage = 750,
            updatedAt = Timestamp(2000L, 0)
        )

        val merged = AttendanceSheetEngine.deduplicateSheets(listOf(older, newer))
        assertEquals(1, merged.size)
        val sheet = merged.first()
        assertEquals("PRESENT", sheet.dayStatuses["01"])
        assertEquals("HALF_DAY", sheet.dayStatuses["02"])
        assertEquals("PRESENT", sheet.dayStatuses["03"])
        assertEquals(2, sheet.presentCount)
        assertEquals(1, sheet.halfDayCount)
    }

    @Test
    fun `lucky command parser handles present half-day yesterday monthly total disambiguation and confirmation`() {
        val ravi = LabourProfile(id = "w_ravi", fullName = "Ravi Kumar", expectedDailyWage = 800, occupation = "Mason")
        val suresh = LabourProfile(id = "w_suresh", fullName = "Suresh Reddy", expectedDailyWage = 700, occupation = "Helper")
        val workers = listOf(ravi, suresh)

        val currentMonth = BharatConstants.currentYearMonth()
        val raviSheet = MonthlyAttendance(
            id = "c1_w_ravi_$currentMonth",
            labourId = "w_ravi",
            labourName = "Ravi Kumar",
            contractorId = "c1",
            yearMonth = currentMonth,
            dayStatuses = mapOf("01" to "PRESENT", "02" to "PRESENT", "03" to "HALF_DAY"),
            dayOvertime = mapOf("01" to 2.0),
            dailyWage = 800,
            overtimeRate = 125
        )

        // 1. "Mark Ravi present today" -> requires confirmation before changing data
        val presentOutcome = LuckyCommandParser.parse(
            rawUtterance = "Mark Ravi present today",
            workers = workers,
            attendanceSheets = listOf(raviSheet),
            role = UserRole.CONTRACTOR,
            language = AppLanguage.EN,
            selectedMonth = currentMonth
        )
        assertTrue("Expected ConfirmAction, got $presentOutcome", presentOutcome is LuckyCommandOutcome.ConfirmAction)
        val presentAction = (presentOutcome as LuckyCommandOutcome.ConfirmAction).action
        assertEquals("w_ravi", presentAction.worker?.id)
        assertEquals(AttendanceStatus.PRESENT, presentAction.newStatus)
        assertEquals(BharatConstants.currentYearMonth(), presentAction.yearMonth)
        assertEquals(BharatConstants.currentDayKey(), presentAction.dayKey)

        // 2. "Ravi half day yesterday" -> yesterday's exact date + HALF_DAY + confirmation
        val (yMonth, yDay) = BharatConstants.offsetDateFromToday(-1)
        val halfOutcome = LuckyCommandParser.parse(
            rawUtterance = "Ravi half day yesterday",
            workers = workers,
            attendanceSheets = listOf(raviSheet),
            role = UserRole.CONTRACTOR,
            language = AppLanguage.EN,
            selectedMonth = currentMonth
        )
        assertTrue("Expected ConfirmAction, got $halfOutcome", halfOutcome is LuckyCommandOutcome.ConfirmAction)
        val halfAction = (halfOutcome as LuckyCommandOutcome.ConfirmAction).action
        assertEquals("w_ravi", halfAction.worker?.id)
        assertEquals(AttendanceStatus.HALF_DAY, halfAction.newStatus)
        assertEquals(yMonth, halfAction.yearMonth)
        assertEquals(yDay, halfAction.dayKey)

        // 3. "Show Ravi's total this month" -> instant read-only reply with days and wage
        val totalOutcome = LuckyCommandParser.parse(
            rawUtterance = "Show Ravi's total this month",
            workers = workers,
            attendanceSheets = listOf(raviSheet),
            role = UserRole.CONTRACTOR,
            language = AppLanguage.EN,
            selectedMonth = currentMonth
        )
        assertTrue("Expected InstantReply, got $totalOutcome", totalOutcome is LuckyCommandOutcome.InstantReply)
        val reply = (totalOutcome as LuckyCommandOutcome.InstantReply).replyText
        assertTrue(reply.contains("Ravi Kumar"))
        assertTrue(reply.contains("2"))
        assertTrue(reply.contains("₹2,250") || reply.contains("2,250") || reply.contains("2250"))

        // 4. Ambiguous name ("Ravi" when two Ravis exist) -> AskWhichWorker
        val twoRavis = listOf(
            ravi,
            LabourProfile(id = "w_ravi2", fullName = "Ravi Teja", expectedDailyWage = 900, occupation = "Painter")
        )
        val ambiguous = LuckyCommandParser.parse(
            rawUtterance = "Mark Ravi present today",
            workers = twoRavis,
            attendanceSheets = emptyList(),
            role = UserRole.CONTRACTOR,
            language = AppLanguage.EN,
            selectedMonth = currentMonth
        )
        assertTrue("Expected AskWhichWorker, got $ambiguous", ambiguous is LuckyCommandOutcome.AskWhichWorker)
        val ask = ambiguous as LuckyCommandOutcome.AskWhichWorker
        assertEquals(2, ask.candidates.size)

        // Picking one candidate transitions cleanly into ConfirmAction
        val resolved = LuckyCommandParser.resolveWorkerSelection(
            worker = ask.candidates.last(),
            intent = ask.templateAction,
            attendanceSheets = emptyList()
        )
        assertTrue(resolved is LuckyCommandOutcome.ConfirmAction)
        assertEquals("w_ravi2", (resolved as LuckyCommandOutcome.ConfirmAction).action.worker?.id)

        // 5. Mark all present today -> ConfirmAction with isMarkAll = true
        val markAllOutcome = LuckyCommandParser.parse(
            rawUtterance = "Mark all present today",
            workers = workers,
            attendanceSheets = emptyList(),
            role = UserRole.CONTRACTOR,
            language = AppLanguage.EN,
            selectedMonth = currentMonth
        )
        assertTrue(markAllOutcome is LuckyCommandOutcome.ConfirmAction)
        assertTrue((markAllOutcome as LuckyCommandOutcome.ConfirmAction).action.isMarkAll)
    }

    @Test
    fun `lucky speaking speed is locked to 0_95x`() {
        assertEquals(0.95f, LuckyVoicePolicy.FIXED_SPEECH_RATE, 0.001f)
        val prompt = LuckyVoicePolicy.buildGeminiTtsPrompt("Ravi marked present.", AppLanguage.EN)
        assertTrue(prompt.contains("0.95x"))
    }

    @Test
    fun `app strings use LAC only and never show full form`() {
        AppLanguage.entries.forEach { lang ->
            val s = stringsFor(lang)
            assertEquals("LAC", s.appTitle)
            assertFalse("appSubtitle for $lang must not contain full form", s.appSubtitle.contains("Labourers-Attendance", ignoreCase = true))
            assertFalse("upiDisclaimer for $lang must not contain full form", s.upiDisclaimer.contains("Labourers-Attendance", ignoreCase = true))
        }
    }

    @Test
    fun `backup and restore round-trips attendance and salaries and rejects corrupt files`() {
        val account = UserAccount(
            id = "c1",
            userId = "c1",
            displayName = "Ramesh Contractor",
            role = "CONTRACTOR",
            languageCode = "en"
        )
        val sheet = MonthlyAttendance(
            id = "c1_w1_2026-03",
            labourId = "w1",
            labourName = "Ravi",
            contractorId = "c1",
            yearMonth = "2026-03",
            dayStatuses = mapOf("01" to "PRESENT", "02" to "HALF_DAY"),
            dayOvertime = mapOf("01" to 1.5),
            dailyWage = 850,
            overtimeRate = 132
        )
        val salary = SalaryRecord(
            id = "c1_w1_2026-03",
            labourId = "w1",
            labourName = "Ravi",
            contractorId = "c1",
            yearMonth = "2026-03",
            dailyWage = 850,
            daysPresent = 1,
            halfDays = 1,
            overtimeHours = 1.5,
            overtimeRate = 132,
            netPayable = 1473
        )
        val json = BackupRestoreManager.encodeBackup(
            account = account,
            attendanceSheets = listOf(sheet),
            salaryRecords = listOf(salary)
        )

        val decoded = BackupRestoreManager.decodeBackup(json)
        assertTrue("Valid backup must decode cleanly", decoded.isSuccess)
        val payload = decoded.getOrThrow()
        assertEquals("LAC", payload.appName)
        assertEquals(1, payload.attendanceSheets.size)
        assertEquals(1, payload.salaryRecords.size)
        assertEquals("PRESENT", payload.attendanceSheets.first().dayStatuses["01"])
        assertEquals(1473, payload.salaryRecords.first().netPayable)

        // Corrupt & empty files must fail cleanly with readable messages
        assertTrue(BackupRestoreManager.decodeBackup("").isFailure)
        assertTrue(BackupRestoreManager.decodeBackup("{not valid json").isFailure)
        assertTrue(BackupRestoreManager.decodeBackup("""{"app":"OTHER","attendanceSheets":[]}""").isFailure)
    }

    @Test
    fun `salary calculation handles odd daily wages fractional OT and clamps negative net to zero`() {
        val dailyWage = 851
        val daysPresent = 20
        val halfDays = 1
        val otHours = 2.5
        val otRate = 133
        val bonus = 200
        val advance = 1000
        val deductions = 150

        val exactDoubleSum = (daysPresent * dailyWage.toDouble()) +
            (halfDays * (dailyWage / 2.0)) +
            (otHours * otRate) +
            bonus - advance - deductions

        val computed = BharatConstants.calculateNetPayable(
            dailyWage = dailyWage,
            daysPresent = daysPresent,
            halfDays = halfDays,
            overtimeHours = otHours,
            overtimeRate = otRate,
            bonus = bonus,
            advance = advance,
            deductions = deductions
        )
        assertEquals(exactDoubleSum.roundToInt(), computed)

        // Deductions > gross pay must clamp safely to 0 (never negative)
        val clamped = BharatConstants.calculateNetPayable(
            dailyWage = 500,
            daysPresent = 1,
            halfDays = 0,
            overtimeHours = 0.0,
            overtimeRate = 0,
            bonus = 0,
            advance = 2000,
            deductions = 500
        )
        assertEquals(0, clamped)
    }
}
