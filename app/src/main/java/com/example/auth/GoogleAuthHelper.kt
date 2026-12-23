package com.example.auth

import android.content.Context
import androidx.credentials.CredentialManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Interactive One-Tap Google Sign-In using Jetpack Credential Manager (`GetSignInWithGoogleOption`
 * with automatic `GetGoogleIdOption` fallback) backed by Firebase Authentication.
 *
 * User profile document bootstrapping is handled once by `BharatViewModel.initializeWorkspace()`
 * after `FirebaseAuth.AuthStateListener` transitions into the authenticated workspace, preventing
 * duplicate concurrent `users/{uid}` writes.
 */
fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    scope.launch {
        try {
            when (
                val result = FirebaseAuthManager.signInOrLinkWithGoogle(
                    context = context,
                    credentialManager = credentialManager,
                    linkToExistingUser = false
                )
            ) {
                is FirebaseAuthResult.Success -> onAuthSuccess()
                is FirebaseAuthResult.Collision -> {
                    // Resolve seamlessly into the existing unified account so no duplicate profile is created
                    when (val resolved = FirebaseAuthManager.signInWithResolvedCredential(result.pendingCredential)) {
                        is FirebaseAuthResult.Success -> onAuthSuccess()
                        is FirebaseAuthResult.Failure -> onAuthError(resolved.friendlyMessage)
                        else -> onAuthError(result.friendlyMessage)
                    }
                }
                FirebaseAuthResult.Cancelled -> onAuthCancelled()
                is FirebaseAuthResult.Failure -> onAuthError(result.friendlyMessage)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onAuthError(FirebaseAuthManager.mapFirebaseAuthError(e).first)
        }
    }
}

/**
 * Requests a 6-digit SMS OTP via Firebase Phone Authentication for the chosen country code + mobile number.
 */
fun onSendMobileOtpClicked(
    context: Context,
    country: CountryDialCode,
    rawPhone: String,
    isResend: Boolean = false,
    onOtpSent: (cooldownSec: Int) -> Unit,
    onAutoVerified: () -> Unit = {},
    onError: (message: String, retryAfterSec: Int?) -> Unit,
    scope: CoroutineScope
) {
    val normalized = OtpAuthHelper.normalizeToE164(country, rawPhone)
    if (normalized == null) {
        onError("Please enter a valid ${country.name} mobile number.", null)
        return
    }
    FirebaseAuthManager.sendPhoneOtp(
        context = context,
        e164Phone = normalized,
        isResend = isResend
    ) { result ->
        when (result) {
            is FirebasePhoneSendResult.CodeSent -> onOtpSent(result.cooldownSec)
            is FirebasePhoneSendResult.AutoVerified -> {
                scope.launch { onAutoVerified() }
            }
            is FirebasePhoneSendResult.Failure -> onError(result.friendlyMessage, null)
        }
    }
}

/**
 * Verifies the 6-digit Firebase Phone Auth OTP and establishes (or links to) a unified Firebase UID.
 */
fun onVerifyMobileOtpClicked(
    context: Context,
    country: CountryDialCode,
    rawPhone: String,
    otp: String,
    onAuthSuccess: () -> Unit,
    onError: (message: String, code: String, attemptsRemaining: Int?) -> Unit,
    scope: CoroutineScope
) {
    val cleanOtp = otp.filter { it.isDigit() }
    if (cleanOtp.length != OtpAuthHelper.OTP_LENGTH) {
        onError("Please enter the 6-digit verification code.", "INVALID_OTP", null)
        return
    }
    val normalized = OtpAuthHelper.normalizeToE164(country, rawPhone)
    if (normalized == null) {
        onError("Invalid mobile number. Please go back and check your number.", "INVALID_PHONE", null)
        return
    }
    scope.launch {
        try {
            when (
                val result = FirebaseAuthManager.verifyPhoneOtp(
                    smsCode = cleanOtp,
                    linkToExistingUser = false
                )
            ) {
                is FirebaseAuthResult.Success -> onAuthSuccess()
                is FirebaseAuthResult.Collision -> {
                    when (val resolved = FirebaseAuthManager.signInWithResolvedCredential(result.pendingCredential)) {
                        is FirebaseAuthResult.Success -> onAuthSuccess()
                        is FirebaseAuthResult.Failure -> onError(resolved.friendlyMessage, resolved.errorCode, null)
                        else -> onError(result.friendlyMessage, "ACCOUNT_COLLISION", null)
                    }
                }
                FirebaseAuthResult.Cancelled -> onError("Verification cancelled.", "CANCELLED", null)
                is FirebaseAuthResult.Failure -> onError(result.friendlyMessage, result.errorCode, null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val (msg, code) = FirebaseAuthManager.mapFirebaseAuthError(e)
            onError(msg, code, null)
        }
    }
}

/**
 * Safe sign-out wrapping Credential Manager cleanup inside NonCancellable before FirebaseAuth.signOut().
 */
fun signOutUser(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        FirebaseAuthManager.signOut(credentialManager)
        onSignOutComplete()
    }
}
