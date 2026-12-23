package com.example.auth

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.example.util.AppLogger
import com.google.android.gms.auth.api.phone.SmsRetriever
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status

/**
 * Supported country calling codes for mobile OTP login.
 */
data class CountryDialCode(
    val iso: String,
    val name: String,
    val dialCode: String,
    val minDigits: Int = 7,
    val maxDigits: Int = 12
)

/**
 * Pure, JVM-testable OTP helpers:
 * - Country dial code normalization & E.164 formatting
 * - Zero-permission SMS OTP code extraction
 * - 30-second resend timer and 5-attempt lockout guard
 */
object OtpAuthHelper {

    const val OTP_LENGTH = 6
    const val DEFAULT_RESEND_COOLDOWN_SEC = 30
    const val MAX_VERIFY_ATTEMPTS = 5

    val SUPPORTED_COUNTRIES: List<CountryDialCode> = listOf(
        CountryDialCode(iso = "IN", name = "India", dialCode = "+91", minDigits = 10, maxDigits = 10),
        CountryDialCode(iso = "AE", name = "United Arab Emirates", dialCode = "+971", minDigits = 9, maxDigits = 9),
        CountryDialCode(iso = "SA", name = "Saudi Arabia", dialCode = "+966", minDigits = 9, maxDigits = 9),
        CountryDialCode(iso = "QA", name = "Qatar", dialCode = "+974", minDigits = 8, maxDigits = 8),
        CountryDialCode(iso = "OM", name = "Oman", dialCode = "+968", minDigits = 8, maxDigits = 8),
        CountryDialCode(iso = "KW", name = "Kuwait", dialCode = "+965", minDigits = 8, maxDigits = 8),
        CountryDialCode(iso = "SG", name = "Singapore", dialCode = "+65", minDigits = 8, maxDigits = 8),
        CountryDialCode(iso = "MY", name = "Malaysia", dialCode = "+60", minDigits = 9, maxDigits = 10),
        CountryDialCode(iso = "NP", name = "Nepal", dialCode = "+977", minDigits = 10, maxDigits = 10),
        CountryDialCode(iso = "BD", name = "Bangladesh", dialCode = "+880", minDigits = 10, maxDigits = 10),
        CountryDialCode(iso = "GB", name = "United Kingdom", dialCode = "+44", minDigits = 10, maxDigits = 10),
        CountryDialCode(iso = "US", name = "United States", dialCode = "+1", minDigits = 10, maxDigits = 10)
    )

    val DEFAULT_COUNTRY: CountryDialCode = SUPPORTED_COUNTRIES.first()

    /**
     * Normalizes local mobile digits for the chosen country code and returns an E.164 phone number
     * (e.g. "+919876543210") or null if invalid.
     */
    fun normalizeToE164(country: CountryDialCode, rawLocalInput: String): String? {
        var digits = rawLocalInput.filter { it.isDigit() }
        val ccDigits = country.dialCode.filter { it.isDigit() }
        // Strip leading country code if user pasted full number
        if (digits.length > country.maxDigits && digits.startsWith(ccDigits)) {
            digits = digits.removePrefix(ccDigits)
        }
        // Strip leading trunk zero (e.g. 09876543210)
        if (digits.length == country.maxDigits + 1 && digits.startsWith("0")) {
            digits = digits.drop(1)
        }
        if (digits.length < country.minDigits || digits.length > country.maxDigits) return null
        if (country.iso == "IN" && digits.first() !in '6'..'9') return null
        if (digits.toSet().size == 1) return null // Reject 0000000000 / 9999999999
        return "+$ccDigits$digits"
    }

    /**
     * Masks an E.164 phone number for UI display (e.g. "+91 ••••••3210").
     */
    fun maskPhone(countryCode: String, rawLocal: String): String {
        val digits = rawLocal.filter { it.isDigit() }
        if (digits.length <= 4) return "$countryCode $digits"
        val masked = "•".repeat((digits.length - 4).coerceAtLeast(2)) + digits.takeLast(4)
        return "$countryCode $masked"
    }

    private val OTP_CONTEXT_REGEX = Regex(
        pattern = "(?:otp|code|pin|verification|passcode|mitr)[^\\d]{0,20}(\\d{6})(?!\\d)",
        option = RegexOption.IGNORE_CASE
    )
    private val STANDALONE_6_DIGIT_REGEX = Regex("(?<!\\d)(\\d{6})(?!\\d)")

    /**
     * Extracts a 6-digit OTP code from an incoming SMS Retriever or SMS User Consent message.
     * Prefers codes near OTP keywords, falling back to any standalone 6-digit code.
     */
    fun extractSixDigitOtp(smsText: String?): String? {
        if (smsText.isNullOrBlank()) return null
        OTP_CONTEXT_REGEX.find(smsText)?.groupValues?.getOrNull(1)?.let { return it }
        return STANDALONE_6_DIGIT_REGEX.find(smsText)?.groupValues?.getOrNull(1)
    }

    /**
     * Formats countdown seconds as "00:29" for the 30-second resend timer.
     */
    fun formatCountdown(secondsRemaining: Int): String {
        val safe = secondsRemaining.coerceAtLeast(0)
        val mins = safe / 60
        val secs = safe % 60
        return "%02d:%02d".format(mins, secs)
    }
}

/**
 * Pure state machine for client-side OTP attempt & resend cooldown tracking
 * (mirrors the server-side rate-limit & lockout rules for responsive UX).
 */
data class OtpSessionGuard(
    val resendSecondsRemaining: Int = 0,
    val failedAttempts: Int = 0,
    val maxAttempts: Int = OtpAuthHelper.MAX_VERIFY_ATTEMPTS,
    val isExpired: Boolean = false
) {
    val remainingAttempts: Int
        get() = (maxAttempts - failedAttempts).coerceAtLeast(0)

    val isLockedOut: Boolean
        get() = remainingAttempts <= 0

    val canResend: Boolean
        get() = resendSecondsRemaining <= 0

    fun onOtpSent(cooldownSec: Int = OtpAuthHelper.DEFAULT_RESEND_COOLDOWN_SEC): OtpSessionGuard =
        copy(
            resendSecondsRemaining = cooldownSec.coerceAtLeast(1),
            failedAttempts = 0,
            isExpired = false
        )

    fun onTickSecond(): OtpSessionGuard =
        if (resendSecondsRemaining > 0) copy(resendSecondsRemaining = resendSecondsRemaining - 1) else this

    fun onWrongOtp(serverAttemptsLeft: Int? = null): OtpSessionGuard {
        val nextFailed = if (serverAttemptsLeft != null) {
            (maxAttempts - serverAttemptsLeft).coerceIn(0, maxAttempts)
        } else {
            (failedAttempts + 1).coerceAtMost(maxAttempts)
        }
        return copy(failedAttempts = nextFailed)
    }

    fun onOtpExpired(): OtpSessionGuard = copy(isExpired = true)
}

/**
 * Zero-permission Android OTP auto-reader using Google Play Services SMS Retriever API
 * and SMS User Consent API.
 *
 * Strictly complies with Google Play SMS policies — requires ZERO READ_SMS / RECEIVE_SMS permissions.
 * Registers a scoped BroadcastReceiver only while [enabled] is true and unregisters immediately on dispose.
 */
@Composable
fun RememberSmsOtpAutoReader(
    enabled: Boolean,
    onOtpDetected: (String) -> Unit
) {
    val context = LocalContext.current

    val consentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val message = result.data?.getStringExtra(SmsRetriever.EXTRA_SMS_MESSAGE)
            val code = OtpAuthHelper.extractSixDigitOtp(message)
            if (!code.isNullOrBlank()) {
                onOtpDetected(code)
            }
        }
    }

    DisposableEffect(context, enabled) {
        if (!enabled) {
            return@DisposableEffect onDispose {}
        }

        val client = runCatching { SmsRetriever.getClient(context) }.getOrNull()
        runCatching {
            client?.startSmsRetriever()
            client?.startSmsUserConsent(null)
        }.onFailure { err ->
            AppLogger.d("OtpAutoRead", "SMS auto-read client unavailable on this device: ${err.message}")
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != SmsRetriever.SMS_RETRIEVED_ACTION) return
                val extras = intent.extras ?: return
                @Suppress("DEPRECATION")
                val status = extras.get(SmsRetriever.EXTRA_STATUS) as? Status ?: return
                if (status.statusCode != CommonStatusCodes.SUCCESS) return

                // 1. SMS Retriever API (automatic when SMS contains app hash)
                val directMessage = extras.getString(SmsRetriever.EXTRA_SMS_MESSAGE)
                if (!directMessage.isNullOrBlank()) {
                    val code = OtpAuthHelper.extractSixDigitOtp(directMessage)
                    if (!code.isNullOrBlank()) {
                        onOtpDetected(code)
                        return
                    }
                }

                // 2. SMS User Consent API (one-tap system bottom sheet without SMS permissions)
                @Suppress("DEPRECATION")
                val consentIntent = extras.getParcelable<Intent>(SmsRetriever.EXTRA_CONSENT_INTENT)
                if (consentIntent != null) {
                    runCatching { consentLauncher.launch(consentIntent) }
                        .onFailure { err -> AppLogger.w("OtpAutoRead", "Could not launch SMS consent: ${err.message}") }
                }
            }
        }

        val filter = IntentFilter(SmsRetriever.SMS_RETRIEVED_ACTION)
        val registered = runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                SmsRetriever.SEND_PERMISSION,
                null,
                ContextCompat.RECEIVER_EXPORTED
            )
            true
        }.getOrDefault(false)

        onDispose {
            if (registered) {
                runCatching { context.unregisterReceiver(receiver) }
            }
        }
    }
}
