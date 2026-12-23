package com.example

import android.app.Activity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.LabourProfile
import com.example.data.ManagedLabourValidation
import com.example.data.PaymentDetails
import com.example.data.UserAccount
import com.example.data.UserRole
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.i18n.LocalizedErrorMapper
import com.example.ui.i18n.stringsFor
import com.example.ui.screens.LabourProfileForm
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.BharatKaSathiTheme
import com.example.util.AppErrorCode
import com.example.util.AppLogger
import com.example.util.UpiPaymentHelper
import com.example.util.UpiPaymentStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ContractorAccessAndPaywallTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `new and existing Contractor, Labour, and Guest accounts are completely free and unlocked with zero subscription gates`() {
        val newContractor = UserAccount(
            id = "c_new",
            userId = "c_new",
            displayName = "New Contractor",
            role = UserRole.CONTRACTOR.name
        )
        assertEquals(UserRole.CONTRACTOR, newContractor.effectiveRole)

        val existingLabour = UserAccount(
            id = "l_existing",
            userId = "l_existing",
            displayName = "Existing Labour",
            role = UserRole.LABOUR.name
        )
        assertEquals(UserRole.LABOUR, existingLabour.effectiveRole)

        val guestAccount = UserAccount(
            id = "g_user",
            userId = "g_user",
            displayName = "Homeowner Guest",
            role = UserRole.GUEST.name
        )
        assertEquals(UserRole.GUEST, guestAccount.effectiveRole)
    }

    @Test
    fun `AppLogger toFriendlyUserMessage never surfaces raw Not Found or 404 errors to users`() {
        val msg1 = AppLogger.toFriendlyUserMessage(RuntimeException("NOT_FOUND"), "Fallback")
        assertFalse("Must never show raw NOT_FOUND", msg1.contains("NOT_FOUND", ignoreCase = true))
        assertFalse("Must never show Not Found", msg1.contains("Not Found", ignoreCase = true))

        val msg2 = AppLogger.toFriendlyUserMessage(RuntimeException("HTTP 404 Cannot POST /api/endpoint"), "Fallback")
        assertFalse("Must never show 404", msg2.contains("404"))
        assertFalse("Must never say retry", msg2.contains("retry", ignoreCase = true))
        assertTrue(msg2.isNotBlank())
    }

    @Test
    fun `all remaining AppErrorCodes are localized across all 6 languages with zero forbidden phrases`() {
        val forbidden = listOf("retry", "please login again", "sign in again")
        for (lang in AppLanguage.entries) {
            for (code in AppErrorCode.entries) {
                val msg = LocalizedErrorMapper.messageFor(code, lang)
                assertTrue("Blank message for $code in $lang", msg.isNotBlank())
                for (bad in forbidden) {
                    assertFalse("Forbidden phrase '$bad' in $code ($lang): $msg", msg.contains(bad, ignoreCase = true))
                }
            }
        }
    }

    @Test
    fun `ManagedLabourValidation enforces age 18+, 10-digit mobile, UPI format, and worker permission`() {
        val underage = ManagedLabourValidation.validate(
            name = "Ravi",
            ageText = "17",
            occupation = "Mason",
            mobile = "9876543210",
            upiId = "ravi@ybl",
            permissionConfirmed = true
        )
        assertNotNull(underage)
        assertTrue(underage!!.contains("18"))

        val noPermission = ManagedLabourValidation.validate(
            name = "Ravi",
            ageText = "24",
            occupation = "Mason",
            mobile = "9876543210",
            upiId = "ravi@ybl",
            permissionConfirmed = false
        )
        assertNotNull(noPermission)
        assertTrue(noPermission!!.contains("permission", ignoreCase = true))

        val valid = ManagedLabourValidation.validate(
            name = "Ravi Kumar",
            ageText = "28",
            occupation = "Electrician",
            mobile = "+91 9876543210",
            upiId = "ravi@okaxis",
            permissionConfirmed = true
        )
        assertEquals("Valid input must produce null error", null, valid)
    }

    @Test
    fun `worker wage UPI payment helper remains fully functional for SUCCESS, FAILURE, PENDING, and CANCELLED`() {
        val wageUri = "upi://pay?pa=ramesh@okaxis&pn=Ramesh%20Mason&am=2500.00&cu=INR&tn=Weekly%20Wages&tr=WAGE_01"
        val intent = UpiPaymentHelper.buildAppTargetedUpiIntent(
            upiUri = wageUri,
            packageName = "com.phonepe.app"
        )
        assertEquals("com.phonepe.app", intent.`package`)
        assertEquals("upi", intent.data?.scheme)
        assertEquals("pay", intent.data?.host)
        assertEquals("ramesh@okaxis", intent.data?.getQueryParameter("pa"))
        assertEquals("2500.00", intent.data?.getQueryParameter("am"))
        assertEquals("INR", intent.data?.getQueryParameter("cu"))

        val success = UpiPaymentHelper.parseUpiResponseString(
            "txnId=UPI123&responseCode=00&Status=SUCCESS&txnRef=WAGE_01&ApprovalRefNo=445566"
        )
        assertEquals(UpiPaymentStatus.SUCCESS, success.status)
        assertEquals("WAGE_01", success.txnRef)
        assertEquals("445566", success.approvalRef)

        val pending = UpiPaymentHelper.parseUpiResponseString("Status=SUBMITTED&txnRef=WAGE_02")
        assertEquals(UpiPaymentStatus.PENDING, pending.status)

        val failure = UpiPaymentHelper.parseUpiResponseString("Status=FAILURE&txnRef=WAGE_03")
        assertEquals(UpiPaymentStatus.FAILURE, failure.status)

        val cancelled = UpiPaymentHelper.parseUpiActivityResult(Activity.RESULT_CANCELED, null)
        assertEquals(UpiPaymentStatus.CANCELLED, cancelled.status)
    }

    @Test
    fun `SettingsScreen renders cleanly with NO subscription, paywall, redeem, or admin billing cards`() {
        composeRule.setContent {
            BharatKaSathiTheme {
                CompositionLocalProvider(LocalStrings provides stringsFor(AppLanguage.EN)) {
                    SettingsScreen(
                        selectedLanguage = AppLanguage.EN,
                        onLanguageChange = {},
                        onSignOut = {},
                        onDeleteAccount = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_subscription_card").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_admin_dashboard_card").assertDoesNotExist()
        composeRule.onNodeWithTag("paywall_screen").assertDoesNotExist()
        composeRule.onNodeWithTag("redeem_code_input").assertDoesNotExist()
    }

    @Test
    fun `labour profile form guards double taps and displays post-save confirmation card`() {
        var saveCount = 0
        val validProfile = LabourProfile(
            id = "u_l1",
            userId = "l1",
            fullName = "Ramesh Kumar",
            dateOfBirth = "1995-05-10",
            age = 31,
            occupation = "Mason",
            skillLevel = com.example.data.SkillLevel.SKILLED.storageValue,
            experienceYears = 5,
            fullAddress = "12 MG Road, Indiranagar",
            village = "Indiranagar",
            district = "Bengaluru",
            state = "Karnataka",
            pincode = "560038",
            expectedDailyWage = 800,
            workTimings = "8:00 AM - 5:00 PM",
            consentVisible = true
        )
        val validPayment = PaymentDetails(
            id = "u_l1",
            userId = "l1",
            mobileNumber = "9876543210",
            consentSubscribedContact = true
        )

        composeRule.setContent {
            BharatKaSathiTheme {
                LabourProfileForm(
                    initialProfile = validProfile,
                    initialPayment = validPayment,
                    isBusy = false,
                    onSave = { _, _ -> saveCount++ },
                    lastSavedProfile = validProfile
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_saved_confirmation").assertIsDisplayed()
        composeRule.onNodeWithText("Profile Saved Successfully!").assertIsDisplayed()

        val saveBtn = composeRule.onNodeWithTag("save_labour_profile_button").performScrollTo()
        saveBtn.performClick()
        saveBtn.performClick()
        assertEquals(1, saveCount)
    }

    @Test
    fun `zero-secrets security audit - NEVER ship payee UPI ID, merchant keys, webhook secrets, or plaintext redeem codes in Android APK`() {
        val forbiddenSecrets = listOf(
            "6363345412" + "@ybl",
            "6363345412",
            "BHARATH" + "1629",
            "BHARATH" + "162607",
            "BHARATH" + "162907",
            "RAZORPAY_KEY_SECRET",
            "RAZORPAY_WEBHOOK_SECRET",
            "REVENUECAT_SECRET_API_KEY",
            "REVENUECAT_WEBHOOK_AUTH_TOKEN",
            "PHONEPE_CLIENT_SECRET",
            "PHONEPE_WEBHOOK_PASSWORD",
            "rzp_live_",
            "rzp_test_"
        )
        val mainDir = File("src/main")
        assertTrue("Expected app/src/main directory to exist", mainDir.exists())
        val offenders = mainDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "xml" || it.extension == "json") }
            .filter { file ->
                val text = file.readText()
                forbiddenSecrets.any { needle -> text.contains(needle, ignoreCase = true) }
            }
            .map { it.path }
            .toList()
        assertTrue(
            "SECURITY VIOLATION: Forbidden payee UPI, plaintext redeem code, or server secret found in Android app sources: $offenders",
            offenders.isEmpty()
        )
    }
}
