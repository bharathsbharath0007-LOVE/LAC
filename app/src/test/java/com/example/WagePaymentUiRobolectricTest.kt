package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.data.AttendanceStatus
import com.example.data.BharatRepository
import com.example.data.LabourProfile
import com.example.data.MonthlyAttendance
import com.example.data.PaymentDetails
import com.example.data.SalaryRecord
import com.example.data.SalaryStatus
import com.example.data.UserAccount
import com.example.data.UserRole
import com.example.data.WagePaymentRecord
import com.example.data.WagePaymentRepository
import com.example.ui.screens.SalaryCalculatorScreen
import com.example.ui.theme.BharatKaSathiTheme
import com.example.util.UpiPaymentHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WagePaymentUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val worker = LabourProfile(
        id = "lab_ravi_1",
        userId = "uid_ravi_linked",
        fullName = "Ravi Kumar",
        occupation = "Mason",
        expectedDailyWage = 850
    )

    private val sheet = MonthlyAttendance(
        id = "att_ravi_2026_12",
        labourId = "lab_ravi_1",
        yearMonth = "2026-12",
        dailyWage = 850,
        dayStatuses = mapOf(
            "01" to AttendanceStatus.PRESENT.name,
            "02" to AttendanceStatus.PRESENT.name
        )
    )

    private val contractorAccount = UserAccount(
        id = "uid_contractor_1",
        userId = "uid_contractor_1",
        role = UserRole.CONTRACTOR.name,
        displayName = "Suresh Contractor",
        companyName = "Suresh Builders"
    )

    @Test
    fun `contractor taps Pay via Razorpay, reviews confirm sheet, and proceeds with computed totals`() {
        var clicked = false
        var capturedWorkerId = ""
        var capturedWage = 0
        var capturedDays = 0
        var preloaded = false

        composeRule.setContent {
            BharatKaSathiTheme {
                SalaryCalculatorScreen(
                    role = UserRole.CONTRACTOR,
                    selectedMonth = "2026-12",
                    onSelectMonth = {},
                    workers = listOf(worker),
                    attendanceSheets = listOf(sheet),
                    account = contractorAccount,
                    onSaveSalaryRecord = { _, _, _, _, _, _, _, _, _ -> },
                    onPayViaRazorpay = { w, wage, p, _, _, _, _, _, _ ->
                        clicked = true
                        capturedWorkerId = w.id
                        capturedWage = wage
                        capturedDays = p
                    },
                    onPreloadRazorpay = { preloaded = true }
                )
            }
        }
        composeRule.waitForIdle()
        assertTrue("Razorpay Checkout should NOT eagerly preload before user taps Pay", !preloaded)

        composeRule.onNodeWithTag("pay_via_razorpay_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        // Confirm bottom sheet appears and triggers lazy preload on real devices
        composeRule.onNodeWithTag("confirm_wage_payment_sheet").assertIsDisplayed()
        assertTrue("Razorpay Checkout should preload when Confirm Payment sheet opens", preloaded)
        composeRule.onNodeWithText("Confirm Wage Payment").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_proceed_payment_button").performClick()
        composeRule.waitForIdle()

        assertTrue(clicked)
        assertEquals("lab_ravi_1", capturedWorkerId)
        assertEquals(850, capturedWage)
        assertEquals(2, capturedDays)
    }

    @Test
    fun `status card renders PENDING state with Check Status button and no dismiss button`() {
        var refreshed = false
        composeRule.setContent {
            BharatKaSathiTheme {
                SalaryCalculatorScreen(
                    role = UserRole.CONTRACTOR,
                    selectedMonth = "2026-12",
                    onSelectMonth = {},
                    workers = listOf(worker),
                    attendanceSheets = listOf(sheet),
                    account = contractorAccount,
                    onSaveSalaryRecord = { _, _, _, _, _, _, _, _, _ -> },
                    activeWagePayment = WagePaymentRecord(
                        orderId = "order_test_123",
                        status = "PENDING",
                        amountInr = 1700.0
                    ),
                    onPayViaRazorpay = { _, _, _, _, _, _, _, _, _ -> },
                    onRefreshWagePaymentStatus = { refreshed = true },
                    onDismissWagePaymentStatus = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("wage_payment_status_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("PENDING").assertIsDisplayed()
        composeRule.onNodeWithText("Order: order_test_123").assertIsDisplayed()
        composeRule.onNodeWithTag("dismiss_payment_status_button").assertDoesNotExist()
        composeRule.onNodeWithTag("refresh_payment_status_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(refreshed)
    }

    @Test
    fun `status card renders PAID state with payment id and dismiss button`() {
        var dismissed = false
        composeRule.setContent {
            BharatKaSathiTheme {
                SalaryCalculatorScreen(
                    role = UserRole.CONTRACTOR,
                    selectedMonth = "2026-12",
                    onSelectMonth = {},
                    workers = listOf(worker),
                    attendanceSheets = listOf(sheet),
                    account = contractorAccount,
                    onSaveSalaryRecord = { _, _, _, _, _, _, _, _, _ -> },
                    activeWagePayment = WagePaymentRecord(
                        orderId = "order_test_456",
                        status = "PAID",
                        amountInr = 1700.0,
                        razorpayPaymentId = "pay_sample_789"
                    ),
                    onPayViaRazorpay = { _, _, _, _, _, _, _, _, _ -> },
                    onDismissWagePaymentStatus = { dismissed = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("wage_payment_status_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("PAID").assertIsDisplayed()
        composeRule.onNodeWithText("Payment ID: pay_sample_789").assertIsDisplayed()
        composeRule.onNodeWithTag("dismiss_payment_status_button")
            .performScrollTo()
            .performClick()
        assertTrue(dismissed)
    }

    @Test
    fun `status card renders FAILED state with server failure reason and Retry button`() {
        composeRule.setContent {
            BharatKaSathiTheme {
                SalaryCalculatorScreen(
                    role = UserRole.CONTRACTOR,
                    selectedMonth = "2026-12",
                    onSelectMonth = {},
                    workers = listOf(worker),
                    attendanceSheets = listOf(sheet),
                    account = contractorAccount,
                    onSaveSalaryRecord = { _, _, _, _, _, _, _, _, _ -> },
                    activeWagePayment = WagePaymentRecord(
                        orderId = "order_test_fail",
                        status = "FAILED",
                        amountInr = 1700.0,
                        failureReason = "Insufficient balance"
                    ),
                    onPayViaRazorpay = { _, _, _, _, _, _, _, _, _ -> },
                    onDismissWagePaymentStatus = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("wage_payment_status_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("FAILED").assertIsDisplayed()
        composeRule.onNodeWithText("Insufficient balance").assertIsDisplayed()
        composeRule.onNodeWithTag("retry_payment_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_wage_payment_sheet").assertIsDisplayed()
    }

    @Test
    fun `already paid salary hides Pay button and shows verified paid banner`() {
        val paidSalary = SalaryRecord(
            id = "sal_1",
            labourId = "lab_ravi_1",
            yearMonth = "2026-12",
            netPayable = 1700,
            status = SalaryStatus.PAID.name,
            upiRef = "pay_verified_999",
            paidDate = "2026-12-21"
        )
        composeRule.setContent {
            BharatKaSathiTheme {
                SalaryCalculatorScreen(
                    role = UserRole.CONTRACTOR,
                    selectedMonth = "2026-12",
                    onSelectMonth = {},
                    workers = listOf(worker),
                    attendanceSheets = listOf(sheet),
                    account = contractorAccount,
                    salaryRecords = listOf(paidSalary),
                    onSaveSalaryRecord = { _, _, _, _, _, _, _, _, _ -> },
                    onPayViaRazorpay = { _, _, _, _, _, _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("salary_already_paid_banner")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("pay_via_razorpay_button").assertDoesNotExist()
    }

    @Test
    fun `unlinked worker shows inline hint and disables Pay via Razorpay button`() {
        val unlinkedWorker = worker.copy(id = "lab_offline_1", userId = "")
        composeRule.setContent {
            BharatKaSathiTheme {
                SalaryCalculatorScreen(
                    role = UserRole.CONTRACTOR,
                    selectedMonth = "2026-12",
                    onSelectMonth = {},
                    workers = listOf(unlinkedWorker),
                    attendanceSheets = listOf(sheet.copy(labourId = "lab_offline_1")),
                    account = contractorAccount,
                    onSaveSalaryRecord = { _, _, _, _, _, _, _, _, _ -> },
                    onPayViaRazorpay = { _, _, _, _, _, _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("unlinked_worker_payment_hint")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("pay_via_razorpay_button")
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun `Pay via Razorpay button is hidden for Labour and Guest roles`() {
        composeRule.setContent {
            BharatKaSathiTheme {
                SalaryCalculatorScreen(
                    role = UserRole.LABOUR,
                    selectedMonth = "2026-12",
                    onSelectMonth = {},
                    workers = listOf(worker),
                    attendanceSheets = listOf(sheet),
                    account = contractorAccount.copy(role = UserRole.LABOUR.name),
                    onSaveSalaryRecord = { _, _, _, _, _, _, _, _, _ -> },
                    onPayViaRazorpay = { _, _, _, _, _, _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pay_via_razorpay_button").assertDoesNotExist()
    }

    @Test
    fun `salaryRecordDocId and sanitizePrefillPhone produce clean expected values`() {
        val id = BharatRepository.salaryRecordDocId("contractor12345", "labour_abcdef123456789", "2026-12")
        assertEquals("sal_contract_labour_abcdef123_2026-12", id)

        assertEquals("9876543210", WagePaymentRepository.sanitizePrefillPhone("+91 98765-43210"))
        assertEquals("9876543210", WagePaymentRepository.sanitizePrefillPhone("09876543210"))
        assertEquals("9876543210", WagePaymentRepository.sanitizePrefillPhone("9876543210"))
        assertEquals("", WagePaymentRepository.sanitizePrefillPhone("12345"))
    }

    @Test
    fun `direct PhonePe UPI sheet opens and saves normalized UTR receipt`() {
        var savedRef = ""
        val upiMap = mapOf(
            "lab_ravi_1" to PaymentDetails(
                labourId = "lab_ravi_1",
                upiId = "ravi@ybl"
            )
        )
        composeRule.setContent {
            BharatKaSathiTheme {
                SalaryCalculatorScreen(
                    role = UserRole.CONTRACTOR,
                    selectedMonth = "2026-12",
                    onSelectMonth = {},
                    workers = listOf(worker),
                    attendanceSheets = listOf(sheet),
                    account = contractorAccount,
                    workerPaymentDetailsMap = upiMap,
                    onSaveSalaryRecord = { _, _, _, _, _, _, _, _, _ -> },
                    onRecordUpiPayment = { _, _, _, _, _, _, _, _, _, ref ->
                        savedRef = ref
                    }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pay_via_phonepe_upi_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("phonepe_upi_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("enter_utr_manually_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("save_upi_ref_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("upi_ref_input").performTextInput("4341 2987 6543")
        composeRule.onNodeWithTag("confirm_save_upi_ref_button").performClick()
        composeRule.waitForIdle()

        assertEquals("434129876543", savedRef)
    }

    @Test
    fun `worker without UPI ID shows helpful hint instead of broken PhonePe button`() {
        composeRule.setContent {
            BharatKaSathiTheme {
                SalaryCalculatorScreen(
                    role = UserRole.CONTRACTOR,
                    selectedMonth = "2026-12",
                    onSelectMonth = {},
                    workers = listOf(worker),
                    attendanceSheets = listOf(sheet),
                    account = contractorAccount,
                    workerPaymentDetailsMap = emptyMap(),
                    onSaveSalaryRecord = { _, _, _, _, _, _, _, _, _ -> },
                    onRecordUpiPayment = { _, _, _, _, _, _, _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("missing_worker_upi_hint")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("pay_via_phonepe_upi_button").assertDoesNotExist()
    }

    @Test
    fun `buildWageUpiUri constructs clean NPCI payment link with exact amount`() {
        val uri = UpiPaymentHelper.buildWageUpiUri(
            upiId = "ravi@ybl",
            payeeName = "Ravi Kumar",
            amountInr = 1700,
            note = "LAC Salary Dec 2026"
        )
        assertTrue(uri.startsWith("upi://pay?"))
        assertTrue(uri.contains("pa=ravi%40ybl"))
        assertTrue(uri.contains("am=1700.00"))
        assertTrue(uri.contains("cu=INR"))
    }
}
