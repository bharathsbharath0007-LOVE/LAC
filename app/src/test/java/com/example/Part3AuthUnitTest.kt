package com.example

import com.example.auth.OtpAuthHelper
import com.example.auth.OtpSessionGuard
import com.example.auth.SecureTokenStorage
import org.junit.Assert.*
import org.junit.Test

/**
 * Deterministic JVM unit tests for Part 3 — Unified Mobile OTP & Google Sign-In Authentication.
 */
class Part3AuthUnitTest {

    @Test
    fun `country code phone normalization handles India UAE US and rejects invalid numbers`() {
        val india = OtpAuthHelper.SUPPORTED_COUNTRIES.first { it.iso == "IN" }
        val uae = OtpAuthHelper.SUPPORTED_COUNTRIES.first { it.iso == "AE" }
        val us = OtpAuthHelper.SUPPORTED_COUNTRIES.first { it.iso == "US" }

        assertEquals("+919876543210", OtpAuthHelper.normalizeToE164(india, "9876543210"))
        assertEquals("+919876543210", OtpAuthHelper.normalizeToE164(india, "09876543210"))
        assertEquals("+919876543210", OtpAuthHelper.normalizeToE164(india, "+91 98765-43210"))
        assertNull(OtpAuthHelper.normalizeToE164(india, "1234567890"))
        assertNull(OtpAuthHelper.normalizeToE164(india, "9999999999"))
        assertNull(OtpAuthHelper.normalizeToE164(india, "98765"))

        assertEquals("+971501234567", OtpAuthHelper.normalizeToE164(uae, "50 123 4567"))
        assertEquals("+14155550199", OtpAuthHelper.normalizeToE164(us, "(415) 555-0199"))
    }

    @Test
    fun `sms otp extraction parses SMS Retriever and User Consent messages accurately`() {
        val retrieverSms = "<#> Your Mitr login OTP is 482910. Valid for 5 minutes.\nFA+9qCX9VSu"
        assertEquals("482910", OtpAuthHelper.extractSixDigitOtp(retrieverSms))

        val genericSms = "Use 739204 to verify your Mitr account. Do not share."
        assertEquals("739204", OtpAuthHelper.extractSixDigitOtp(genericSms))

        val nonOtpSms = "Your parcel order #12345678 is out for delivery."
        assertNull(OtpAuthHelper.extractSixDigitOtp(nonOtpSms))
        assertNull(OtpAuthHelper.extractSixDigitOtp(""))
        assertNull(OtpAuthHelper.extractSixDigitOtp(null))
    }

    @Test
    fun `otp session guard enforces 30 second resend timer 5 attempt lockout and expiry reset`() {
        var guard = OtpSessionGuard()
        assertTrue(guard.canResend)
        assertFalse(guard.isLockedOut)
        assertEquals(5, guard.remainingAttempts)

        // Send OTP -> 30s cooldown starts
        guard = guard.onOtpSent(30)
        assertFalse(guard.canResend)
        assertEquals(30, guard.resendSecondsRemaining)
        assertEquals("00:30", OtpAuthHelper.formatCountdown(guard.resendSecondsRemaining))

        // Tick down 30 seconds -> resend becomes enabled
        repeat(30) { guard = guard.onTickSecond() }
        assertTrue(guard.canResend)
        assertEquals("00:00", OtpAuthHelper.formatCountdown(guard.resendSecondsRemaining))

        // 4 wrong attempts -> 1 attempt left, not yet locked
        repeat(4) { guard = guard.onWrongOtp() }
        assertEquals(1, guard.remainingAttempts)
        assertFalse(guard.isLockedOut)

        // 5th wrong attempt -> locked out until resend
        guard = guard.onWrongOtp()
        assertEquals(0, guard.remainingAttempts)
        assertTrue(guard.isLockedOut)

        // Resend resets attempts and expiry cleanly
        guard = guard.onOtpExpired()
        assertTrue(guard.isExpired)
        guard = guard.onOtpSent(30)
        assertFalse(guard.isExpired)
        assertFalse(guard.isLockedOut)
        assertEquals(5, guard.remainingAttempts)
    }

    @Test
    fun `phone masking and sha256 hashing are deterministic and hide raw values`() {
        val masked = OtpAuthHelper.maskPhone("+91", "9876543210")
        assertTrue(masked.startsWith("+91 "))
        assertTrue(masked.endsWith("3210"))
        assertFalse(masked.contains("987654"))

        val hash1 = SecureTokenStorage.sha256Hex("mitr-device-v1:sample-id")
        val hash2 = SecureTokenStorage.sha256Hex("mitr-device-v1:sample-id")
        assertEquals(64, hash1.length)
        assertEquals(hash1, hash2)
        assertFalse(hash1.contains("sample-id"))
    }
}
