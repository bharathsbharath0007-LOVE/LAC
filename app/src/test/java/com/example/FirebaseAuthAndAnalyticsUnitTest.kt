package com.example

import com.example.auth.FirebaseAuthManager
import com.example.auth.OtpAuthHelper
import com.example.auth.OtpSessionGuard
import com.example.util.MitrAnalytics
import com.google.firebase.FirebaseNetworkException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirebaseAuthAndAnalyticsUnitTest {

    @Test
    fun analyticsSanitizerDropsAllPiiKeysAndScrubsEmailAndPhoneValues() {
        val raw = mapOf(
            "screen" to "home",
            "phone" to "+919876543210",
            "mobile_number" to "9876543210",
            "email" to "ramesh@gmail.com",
            "display_name" to "Ramesh Kumar",
            "upi_id" to "ramesh@okaxis",
            "otp" to "123456",
            "note" to "Contact ramesh@gmail.com or +91 98765 43210 for help"
        )

        val clean = MitrAnalytics.sanitizeParams(raw)

        assertEquals("home", clean["screen"])
        assertFalse("phone key must be stripped", clean.containsKey("phone"))
        assertFalse("mobile_number key must be stripped", clean.containsKey("mobile_number"))
        assertFalse("email key must be stripped", clean.containsKey("email"))
        assertFalse("display_name key must be stripped", clean.containsKey("display_name"))
        assertFalse("upi_id key must be stripped", clean.containsKey("upi_id"))
        assertFalse("otp key must be stripped", clean.containsKey("otp"))

        val scrubbedNote = clean["note"].orEmpty()
        assertFalse("email must be redacted", scrubbedNote.contains("ramesh@gmail.com"))
        assertFalse("phone must be redacted", scrubbedNote.contains("98765"))
        assertTrue(scrubbedNote.contains("[redacted_email]"))
        assertTrue(scrubbedNote.contains("[redacted_phone]"))
    }

    @Test
    fun firebaseAuthErrorMapperProducesFriendlyNetworkAndExpiryMessages() {
        val (netMsg, netCode) = FirebaseAuthManager.mapFirebaseAuthError(
            FirebaseNetworkException("A network error has occurred")
        )
        assertEquals("NETWORK_ERROR", netCode)
        assertTrue(netMsg.contains("internet", ignoreCase = true))

        val (expMsg, expCode) = FirebaseAuthManager.mapFirebaseAuthError(
            IllegalStateException("The SMS code has expired")
        )
        assertEquals("OTP_EXPIRED", expCode)
        assertTrue(expMsg.contains("expired", ignoreCase = true))

        val (shaMsg, shaCode) = FirebaseAuthManager.mapFirebaseAuthError(
            androidx.credentials.exceptions.NoCredentialException("[28444] Developer console is not set up correctly")
        )
        assertEquals("CONFIG_ERROR", shaCode)
        assertTrue(shaMsg.contains("SHA-1", ignoreCase = true))

        val (noAcctMsg, noAcctCode) = FirebaseAuthManager.mapFirebaseAuthError(
            androidx.credentials.exceptions.NoCredentialException("No credentials available")
        )
        assertEquals("NO_GOOGLE_ACCOUNT", noAcctCode)
        assertTrue(noAcctMsg.contains("Google account", ignoreCase = true))

        val (disabledMsg, disabledCode) = FirebaseAuthManager.mapFirebaseAuthError(
            IllegalStateException("OPERATION_NOT_ALLOWED: The given sign-in provider is disabled")
        )
        assertEquals("PROVIDER_DISABLED", disabledCode)
        assertTrue(disabledMsg.contains("Firebase Console", ignoreCase = true))
    }

    @Test
    fun otpNormalizationAndGuardEnforce30SecCooldownAnd5AttemptLockout() {
        val india = OtpAuthHelper.DEFAULT_COUNTRY
        assertEquals("+919876543210", OtpAuthHelper.normalizeToE164(india, "98765 43210"))
        assertEquals("+919876543210", OtpAuthHelper.normalizeToE164(india, "09876543210"))
        assertNull(OtpAuthHelper.normalizeToE164(india, "1234567890"))
        assertNull(OtpAuthHelper.normalizeToE164(india, "9999999999"))

        assertEquals("482910", OtpAuthHelper.extractSixDigitOtp("Your Mitr verification code is 482910."))

        var guard = OtpSessionGuard().onOtpSent(30)
        assertFalse(guard.canResend)
        assertEquals(30, guard.resendSecondsRemaining)
        repeat(30) { guard = guard.onTickSecond() }
        assertTrue(guard.canResend)

        repeat(5) { guard = guard.onWrongOtp() }
        assertTrue(guard.isLockedOut)
        assertEquals(0, guard.remainingAttempts)
        assertNotNull(OtpAuthHelper.formatCountdown(29))
    }

    @Test
    fun crashlyticsBuildIdResourceIsPresentForStartupInit() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val resId = context.resources.getIdentifier(
            "com.google.firebase.crashlytics.mapping_file_id",
            "string",
            context.packageName
        )
        assertTrue("Crashlytics mapping_file_id resource must be generated by Crashlytics Gradle plugin", resId != 0)
        val buildId = context.getString(resId)
        assertTrue("Crashlytics build ID must not be blank", buildId.isNotBlank())
    }

    @Test
    fun firestoreDatabaseIdResolutionHonorsProvisionedNamedDatabase() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val configuredDbId = context.getString(R.string.firestore_database_id)
        assertEquals(
            "ai-studio-android-remixbha-ccb42bad-9d23-494f-8bce-db2de978f722",
            configuredDbId
        )
        assertEquals(
            configuredDbId,
            com.example.firebase.MitrFirebase.resolveFirestoreDatabaseId(configuredDbId)
        )
        assertEquals(
            "(default)",
            com.example.firebase.MitrFirebase.resolveFirestoreDatabaseId("   ")
        )
    }
}

