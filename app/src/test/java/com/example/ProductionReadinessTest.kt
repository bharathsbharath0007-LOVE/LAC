package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.*
import com.example.ui.components.OfflineStatusBanner
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.i18n.stringsFor
import com.example.ui.screens.ContractorAttendanceScreen
import com.example.ui.screens.SalaryCalculatorScreen
import com.example.ui.screens.WorkerDetailScreen
import com.example.ui.theme.BharatKaSathiTheme
import java.util.Calendar
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProductionReadinessTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `dynamic date helpers roll cleanly across year boundaries`() {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, 2027)
            set(Calendar.MONTH, Calendar.JANUARY)
            set(Calendar.DAY_OF_MONTH, 5)
        }
        assertEquals("2027-01", BharatConstants.currentYearMonth(cal))
        assertEquals("05", BharatConstants.currentDayKey(cal))
        assertEquals("2027-01-05", BharatConstants.todayIsoDate(cal))

        val recent = BharatConstants.recentYearMonths(count = 4, baseCalendar = cal)
        assertEquals(listOf("2027-01", "2026-12", "2026-11", "2026-10"), recent)
        assertEquals(6, BharatConstants.AVAILABLE_MONTHS.size)
        assertEquals(BharatConstants.currentYearMonth(), BharatConstants.AVAILABLE_MONTHS.first())
    }

    @Test
    fun `offline status banner appears when disconnected with calm auto-sync message`() {
        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    OfflineStatusBanner(
                        isOnline = false,
                        pendingQueueCount = 2
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_status_banner").assertIsDisplayed()
        composeRule.onNodeWithText(stringsFor(AppLanguage.EN).offlineBannerTitle).assertIsDisplayed()
        composeRule.onNodeWithTag("offline_retry_button").assertDoesNotExist()
    }

    @Test
    fun `offline status banner stays hidden while online`() {
        composeRule.setContent {
            BharatKaSathiTheme {
                OfflineStatusBanner(
                    isOnline = true,
                    pendingQueueCount = 2,
                    isFromCache = true,
                    hasPendingWrites = true,
                    onRetry = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("offline_status_banner").assertDoesNotExist()
    }

    @Test
    fun `worker detail screen shows Reveal Phone for consented worker without bulk paymentDetails`() {
        var revealTapped = false
        val worker = LabourProfile(
            id = "u_lab_1",
            userId = "lab_1",
            fullName = "Suresh Kumar",
            occupation = "Mason",
            experienceYears = 6,
            expectedDailyWage = 900,
            village = "Whitefield",
            district = "Bengaluru Urban",
            state = "Karnataka",
            consentVisible = true,
            availableForWork = true
        )

        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    WorkerDetailScreen(
                        worker = worker,
                        paymentDetails = null,
                        revealedPhone = null,
                        isRevealingPhone = false,
                        onRevealWorkerPhone = { revealTapped = true },
                        reviews = emptyList(),
                        existingOffers = emptyList(),
                        defaultContractorCity = "Bengaluru",
                        defaultContractorAddress = "MG Road",
                        isBusy = false,
                        onSendWorkOffer = { _, _, _, _, _, _ -> },
                        onMarkHireCompleted = {},
                        onRateWorker = { _, _, _ -> },
                        onReportFake = {},
                        onBlockWorker = {},
                        onBack = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("detail_direct_contact_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_reveal_phone_button").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(revealTapped)
    }

    @Test
    fun `worker detail screen switches to Call Directly after server reveals phone`() {
        val worker = LabourProfile(
            id = "u_lab_2",
            userId = "lab_2",
            fullName = "Mahesh Gowda",
            occupation = "Electrician",
            experienceYears = 4,
            expectedDailyWage = 850,
            consentVisible = true
        )

        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    WorkerDetailScreen(
                        worker = worker,
                        paymentDetails = null,
                        revealedPhone = "9876543210",
                        isRevealingPhone = false,
                        onRevealWorkerPhone = {},
                        reviews = emptyList(),
                        existingOffers = emptyList(),
                        defaultContractorCity = "Bengaluru",
                        defaultContractorAddress = "Indiranagar",
                        isBusy = false,
                        onSendWorkOffer = { _, _, _, _, _, _ -> },
                        onMarkHireCompleted = {},
                        onRateWorker = { _, _, _ -> },
                        onReportFake = {},
                        onBlockWorker = {},
                        onBack = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("detail_worker_call_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_worker_whatsapp_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_worker_phone_text").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `salary calculator auto-fills from attendance and saves calculated record`() {
        val month = BharatConstants.currentYearMonth()
        val worker = LabourProfile(
            id = "u_lab_3",
            userId = "lab_3",
            fullName = "Ravi Shankar",
            occupation = "Carpenter",
            expectedDailyWage = 800
        )
        val sheet = MonthlyAttendance(
            id = "att_1",
            labourId = "u_lab_3",
            contractorId = "con_1",
            yearMonth = month,
            dailyWage = 800,
            overtimeRate = 100,
            dayStatuses = mapOf("01" to "PRESENT", "02" to "PRESENT", "03" to "HALF_DAY"),
            dayOvertime = mapOf("01" to 2.0)
        )
        val contractor = UserAccount(
            userId = "con_1",
            role = UserRole.CONTRACTOR.name,
            displayName = "Vikram Builder",
            companyName = "Metro Build"
        )
        var savedPresent = -1
        var savedHalf = -1
        var savedWage = -1

        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    SalaryCalculatorScreen(
                        role = UserRole.CONTRACTOR,
                        selectedMonth = month,
                        onSelectMonth = {},
                        workers = listOf(worker),
                        attendanceSheets = listOf(sheet),
                        account = contractor,
                        onSaveSalaryRecord = { _, wage, present, half, _, _, _, _, _ ->
                            savedWage = wage
                            savedPresent = present
                            savedHalf = half
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("save_salary_record_button").performScrollTo().performClick()
        assertEquals(800, savedWage)
        assertEquals(2, savedPresent)
        assertEquals(1, savedHalf)
    }

    @Test
    fun `contractor attendance empty state navigates to Find Labour`() {
        var navigatedToFindLabour = false
        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    ContractorAttendanceScreen(
                        selectedMonth = BharatConstants.currentYearMonth(),
                        selectedDay = BharatConstants.currentDayKey(),
                        onSelectMonth = {},
                        onSelectDay = {},
                        approvedWorkers = emptyList(),
                        attendanceSheets = emptyList(),
                        onMarkAttendance = { _, _, _ -> },
                        onMarkAllPresent = {},
                        onAutoGenerateSalary = { _, _ -> },
                        attendanceEditLogs = emptyList(),
                        onNavigateFindLabour = { navigatedToFindLabour = true }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("attendance_go_find_labour_button").performScrollTo().performClick()
        assertTrue(navigatedToFindLabour)
    }
}
