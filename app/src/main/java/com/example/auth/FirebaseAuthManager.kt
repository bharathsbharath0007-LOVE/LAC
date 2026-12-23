package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.example.firebase.MitrFirebase
import com.example.util.AppLogger
import com.example.util.MitrAnalytics
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthMissingActivityForRecaptchaException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class LinkedAuthProviders(
    val hasPhone: Boolean = false,
    val hasGoogle: Boolean = false,
    val phoneNumber: String = "",
    val email: String = ""
)

sealed interface FirebasePhoneSendResult {
    data class CodeSent(val verificationId: String, val cooldownSec: Int = OtpAuthHelper.DEFAULT_RESEND_COOLDOWN_SEC) :
        FirebasePhoneSendResult
    data class AutoVerified(val user: FirebaseUser) : FirebasePhoneSendResult
    data class Failure(val friendlyMessage: String, val errorCode: String) : FirebasePhoneSendResult
}

sealed interface FirebaseAuthResult {
    data class Success(val user: FirebaseUser, val wasLinked: Boolean = false) : FirebaseAuthResult
    data class Collision(val friendlyMessage: String, val pendingCredential: AuthCredential) : FirebaseAuthResult
    data object Cancelled : FirebaseAuthResult
    data class Failure(val friendlyMessage: String, val errorCode: String = "AUTH_ERROR") : FirebaseAuthResult
}

tailrec fun Context?.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

/**
 * Production Firebase Authentication manager supporting:
 * 1. Mobile Number Login via Firebase Phone Auth (6-digit OTP, SMS auto-read, 30s resend token, friendly errors)
 * 2. One-Tap Google Sign-In via Jetpack Credential Manager (GetSignInWithGoogleOption + silent GetGoogleIdOption)
 * 3. Unified Account Linking (`linkWithCredential`) so Phone + Google ALWAYS resolve to ONE Firebase UID
 *    with proper `FirebaseAuthUserCollisionException` handling
 * 4. Safe Sign-Out (`NonCancellable`) and server-side Account Deletion
 */
object FirebaseAuthManager {

    private const val TAG = "FirebaseAuthManager"
    private const val PHONE_TIMEOUT_SECONDS = 60L

    @Volatile
    private var lastVerificationId: String? = null

    @Volatile
    private var lastResendToken: PhoneAuthProvider.ForceResendingToken? = null

    @Volatile
    private var lastPhoneE164: String? = null

    private val auth: FirebaseAuth
        get() = MitrFirebase.auth()

    fun currentLinkedProviders(user: FirebaseUser? = auth.currentUser): LinkedAuthProviders {
        if (user == null) return LinkedAuthProviders()
        val providerIds = user.providerData.map { it.providerId }.toSet()
        return LinkedAuthProviders(
            hasPhone = PhoneAuthProvider.PROVIDER_ID in providerIds || !user.phoneNumber.isNullOrBlank(),
            hasGoogle = GoogleAuthProvider.PROVIDER_ID in providerIds,
            phoneNumber = user.phoneNumber.orEmpty(),
            email = user.email.orEmpty()
        )
    }

    private fun resolveWebClientId(context: Context): String? {
        return runCatching {
            val resId = context.resources.getIdentifier(
                "default_web_client_id",
                "string",
                context.packageName
            )
            if (resId != 0) context.getString(resId) else null
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * Silent auto sign-in on startup using `GetGoogleIdOption(filterByAuthorizedAccounts = true)`.
     * Never blocks startup; falls back cleanly to interactive sign-in screen when no authorized credential exists.
     */
    suspend fun attemptSilentGoogleSignIn(
        context: Context,
        credentialManager: CredentialManager
    ): FirebaseUser? {
        auth.currentUser?.let { return it }
        val activity = context.findHostActivity() ?: return null
        val clientId = resolveWebClientId(context) ?: return null

        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        return try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val idToken = GoogleIdTokenCredential.createFrom(cred.data).idToken
                val firebaseCred = GoogleAuthProvider.getCredential(idToken, null)
                val result = auth.signInWithCredential(firebaseCred).await()
                result.user?.also {
                    MitrAnalytics.setAnonymizedUserId(it.uid)
                    MitrAnalytics.logEvent("auth_silent_google_success")
                }
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Interactive Google Sign-In or Account Linking via Jetpack Credential Manager.
     *
     * Tries `GetSignInWithGoogleOption` first (Google's recommended button flow) and automatically
     * falls back to `GetGoogleIdOption(filterByAuthorizedAccounts = false)` if the first request
     * fails due to a non-cancellation Credential Manager error (e.g. certain Play Services / emulator builds).
     */
    suspend fun signInOrLinkWithGoogle(
        context: Context,
        credentialManager: CredentialManager,
        linkToExistingUser: Boolean = auth.currentUser != null
    ): FirebaseAuthResult {
        val activity = context.findHostActivity()
            ?: return FirebaseAuthResult.Failure("Unable to launch Google Sign-In right now.")
        val clientId = resolveWebClientId(context)
            ?: return FirebaseAuthResult.Failure(
                "Google Sign-In is not configured in Firebase yet. Enable Google provider, add SHA-1/SHA-256, and re-download google-services.json.",
                "CONFIG_ERROR"
            )

        val primaryRequest = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(serverClientId = clientId).build())
            .build()

        var primaryError: Exception? = null
        try {
            val cred = credentialManager.getCredential(activity, primaryRequest).credential
            return completeGoogleCredentialSignIn(cred, linkToExistingUser)
        } catch (e: GetCredentialCancellationException) {
            AppLogger.w(TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
            return FirebaseAuthResult.Cancelled
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialException) {
            AppLogger.w(TAG, "Primary GetSignInWithGoogleOption failed (${e.javaClass.simpleName}): ${e.message}", e)
            primaryError = e
        } catch (e: Exception) {
            AppLogger.e(TAG, "Google Sign-In failed", e)
            MitrAnalytics.recordNonFatal(TAG, e)
            val (msg, code) = mapFirebaseAuthError(e)
            return FirebaseAuthResult.Failure(msg, code)
        }

        // Fallback: GetGoogleIdOption with filterByAuthorizedAccounts = false
        val fallbackRequest = GetCredentialRequest.Builder()
            .addCredentialOption(
                GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(clientId)
                    .setAutoSelectEnabled(false)
                    .build()
            )
            .build()

        return try {
            val cred = credentialManager.getCredential(activity, fallbackRequest).credential
            completeGoogleCredentialSignIn(cred, linkToExistingUser)
        } catch (e: GetCredentialCancellationException) {
            AppLogger.w(TAG, "Fallback Google Sign-In cancelled: ${e.message}", e)
            FirebaseAuthResult.Cancelled
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e(TAG, "Fallback GetGoogleIdOption failed (${e.javaClass.simpleName}): ${e.message}", e)
            val preferredError = selectMostInformativeAuthError(primaryError, e)
            MitrAnalytics.recordNonFatal(TAG, preferredError)
            val (msg, code) = mapFirebaseAuthError(preferredError)
            FirebaseAuthResult.Failure(msg, code)
        }
    }

    private suspend fun completeGoogleCredentialSignIn(
        cred: Credential,
        linkToExistingUser: Boolean
    ): FirebaseAuthResult {
        return if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            val idToken = GoogleIdTokenCredential.createFrom(cred.data).idToken
            val firebaseCred = GoogleAuthProvider.getCredential(idToken, null)
            signInOrLinkCredential(firebaseCred, linkToExistingUser, method = "google")
        } else {
            FirebaseAuthResult.Failure("Unexpected Google credential response. Please try again.")
        }
    }

    private fun selectMostInformativeAuthError(first: Exception?, second: Exception): Exception {
        if (first == null) return second
        val firstMsg = first.message.orEmpty()
        val secondMsg = second.message.orEmpty()
        val firstIsConfig = isDeveloperConsoleConfigError(firstMsg)
        val secondIsConfig = isDeveloperConsoleConfigError(secondMsg)
        return when {
            firstIsConfig -> first
            secondIsConfig -> second
            first is GetCredentialProviderConfigurationException || first is GetCredentialUnsupportedException -> first
            else -> second
        }
    }

    private fun isDeveloperConsoleConfigError(message: String): Boolean {
        return message.contains("28444", ignoreCase = true) ||
            message.contains("developer console", ignoreCase = true) ||
            message.contains("DEVELOPER_ERROR", ignoreCase = true) ||
            message.contains("sha-1", ignoreCase = true) ||
            message.contains("sha1", ignoreCase = true) ||
            message.contains("[10]", ignoreCase = true) ||
            message.contains("statusCode=10", ignoreCase = true)
    }

    /**
     * Starts Firebase Phone Auth verification for [e164Phone].
     * Reuses [lastResendToken] when [isResend] is true for the same phone number.
     */
    fun sendPhoneOtp(
        context: Context,
        e164Phone: String,
        isResend: Boolean,
        onResult: (FirebasePhoneSendResult) -> Unit
    ) {
        val activity = context.findHostActivity()
        if (activity == null) {
            onResult(FirebasePhoneSendResult.Failure("Unable to open verification right now.", "NO_ACTIVITY"))
            return
        }

        val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
            override fun onVerificationCompleted(credential: PhoneAuthCredential) {
                // Instant verification or SMS auto-retrieval by Play Services
                val currentUser = auth.currentUser
                val task = if (currentUser != null) {
                    currentUser.linkWithCredential(credential)
                } else {
                    auth.signInWithCredential(credential)
                }
                task.addOnSuccessListener { authRes ->
                    val user = authRes.user
                    if (user != null) {
                        MitrAnalytics.setAnonymizedUserId(user.uid)
                        MitrAnalytics.logEvent("auth_phone_auto_verified")
                        onResult(FirebasePhoneSendResult.AutoVerified(user))
                    } else {
                        onResult(FirebasePhoneSendResult.Failure("Verification failed. Please try again.", "AUTH_ERROR"))
                    }
                }.addOnFailureListener { err ->
                    val (msg, code) = mapFirebaseAuthError(err)
                    onResult(FirebasePhoneSendResult.Failure(msg, code))
                }
            }

            override fun onVerificationFailed(e: com.google.firebase.FirebaseException) {
                AppLogger.w(TAG, "Firebase Phone Auth verification failed: ${e.message}")
                val (msg, code) = mapFirebaseAuthError(e)
                onResult(FirebasePhoneSendResult.Failure(msg, code))
            }

            override fun onCodeSent(
                verificationId: String,
                token: PhoneAuthProvider.ForceResendingToken
            ) {
                lastVerificationId = verificationId
                lastResendToken = token
                lastPhoneE164 = e164Phone
                MitrAnalytics.logEvent("auth_phone_otp_sent")
                onResult(
                    FirebasePhoneSendResult.CodeSent(
                        verificationId = verificationId,
                        cooldownSec = OtpAuthHelper.DEFAULT_RESEND_COOLDOWN_SEC
                    )
                )
            }
        }

        val builder = PhoneAuthOptions.newBuilder(auth)
            .setPhoneNumber(e164Phone)
            .setTimeout(PHONE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .setActivity(activity)
            .setCallbacks(callbacks)

        val resendToken = lastResendToken
        if (isResend && lastPhoneE164 == e164Phone && resendToken != null) {
            builder.setForceResendingToken(resendToken)
        }

        PhoneAuthProvider.verifyPhoneNumber(builder.build())
    }

    /**
     * Verifies the 6-digit SMS OTP code and signs in or links to the currently authenticated Firebase user.
     */
    suspend fun verifyPhoneOtp(
        smsCode: String,
        linkToExistingUser: Boolean = auth.currentUser != null
    ): FirebaseAuthResult {
        val verificationId = lastVerificationId
            ?: return FirebaseAuthResult.Failure(
                "No active OTP found. Tap Resend OTP to request a new code.",
                "OTP_NOT_FOUND"
            )
        val credential = PhoneAuthProvider.getCredential(verificationId, smsCode)
        return signInOrLinkCredential(credential, linkToExistingUser, method = "phone")
    }

    /**
     * Resolves an account collision by signing directly into the existing unified account
     * when the user confirms switching to their existing credential.
     */
    suspend fun signInWithResolvedCredential(credential: AuthCredential): FirebaseAuthResult {
        return try {
            val result = auth.signInWithCredential(credential).await()
            val user = result.user
                ?: return FirebaseAuthResult.Failure("Unable to complete sign-in. Please try again.")
            MitrAnalytics.setAnonymizedUserId(user.uid)
            MitrAnalytics.logEvent("auth_collision_resolved")
            FirebaseAuthResult.Success(user, wasLinked = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val (msg, code) = mapFirebaseAuthError(e)
            FirebaseAuthResult.Failure(msg, code)
        }
    }

    private suspend fun signInOrLinkCredential(
        credential: AuthCredential,
        linkToExistingUser: Boolean,
        method: String
    ): FirebaseAuthResult {
        return try {
            val existingUser = auth.currentUser
            val result = if (linkToExistingUser && existingUser != null) {
                existingUser.linkWithCredential(credential).await()
            } else {
                auth.signInWithCredential(credential).await()
            }
            val user = result.user
                ?: return FirebaseAuthResult.Failure("Sign-in did not return a user session.")
            MitrAnalytics.setAnonymizedUserId(user.uid)
            MitrAnalytics.logEvent(
                if (linkToExistingUser && existingUser != null) "account_linked" else "auth_sign_in_success",
                mapOf("method" to method)
            )
            FirebaseAuthResult.Success(user, wasLinked = linkToExistingUser && existingUser != null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthUserCollisionException) {
            AppLogger.w(TAG, "Account already exists with a different credential: ${e.errorCode}")
            FirebaseAuthResult.Collision(
                friendlyMessage = "This $method account is already registered with LAC. Sign in with your existing account so your profile stays unified.",
                pendingCredential = credential
            )
        } catch (e: Exception) {
            val (msg, code) = mapFirebaseAuthError(e)
            FirebaseAuthResult.Failure(msg, code)
        }
    }

    /**
     * Safe sign-out wrapping Credential Manager cleanup inside NonCancellable before FirebaseAuth.signOut().
     */
    suspend fun signOut(credentialManager: CredentialManager) {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                AppLogger.w(TAG, "Failed to clear credential state: ${e.message}")
            } finally {
                lastVerificationId = null
                lastResendToken = null
                lastPhoneE164 = null
                MitrAnalytics.setAnonymizedUserId(null)
                MitrAnalytics.logEvent("auth_sign_out")
                auth.signOut()
            }
        }
    }

    /**
     * Permanently deletes user profile, subcollections, and Firebase Auth account via Cloud Function
     * (`deleteUserAccount`).
     */
    suspend fun deleteAccount(credentialManager: CredentialManager): Result<Unit> {
        return try {
            MitrFirebase.functions()
                .getHttpsCallable("deleteUserAccount")
                .call()
                .await()
            MitrAnalytics.logEvent("account_deleted")
            signOut(credentialManager)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e(TAG, "Account deletion failed", e)
            MitrAnalytics.recordNonFatal(TAG, e)
            Result.failure(Exception(mapFirebaseAuthError(e).first, e))
        }
    }

    /**
     * Maps Firebase Auth, Credential Manager & Phone Auth exceptions to plain-language
     * user-friendly messages and diagnostic codes.
     */
    fun mapFirebaseAuthError(e: Throwable): Pair<String, String> {
        val rawMsg = listOfNotNull(e.localizedMessage, e.message, e.cause?.message).joinToString(" ")
        return when (e) {
            is FirebaseNetworkException ->
                "No internet connection. Please check your network and try again." to "NETWORK_ERROR"

            is FirebaseTooManyRequestsException ->
                "Too many attempts right now. Please wait a few minutes and try again." to "TOO_MANY_ATTEMPTS"

            is FirebaseAuthMissingActivityForRecaptchaException ->
                "Verification requires an active screen. Please try again." to "RECAPTCHA_ERROR"

            is FirebaseAuthUserCollisionException ->
                "This phone number or Google account is already linked to another LAC account." to "ACCOUNT_COLLISION"

            is FirebaseAuthInvalidCredentialsException -> {
                val code = e.errorCode
                when (code) {
                    "ERROR_INVALID_VERIFICATION_CODE" ->
                        "Incorrect OTP. Please check the 6-digit code and try again." to "WRONG_OTP"
                    "ERROR_SESSION_EXPIRED" ->
                        "This OTP has expired. Tap Resend OTP to get a fresh code." to "OTP_EXPIRED"
                    "ERROR_INVALID_PHONE_NUMBER" ->
                        "Please enter a valid mobile number with country code." to "INVALID_PHONE"
                    "ERROR_INVALID_CREDENTIAL" ->
                        "Google sign-in token was rejected. Make sure Google Sign-In is enabled and SHA-1 is added in Firebase Console." to "CONFIG_ERROR"
                    else ->
                        "Invalid verification details. Please check and try again." to "WRONG_OTP"
                }
            }

            is FirebaseAuthException -> {
                when (e.errorCode) {
                    "ERROR_OPERATION_NOT_ALLOWED" ->
                        "Google Sign-In is not enabled in Firebase Authentication yet. Enable Google in Firebase Console → Authentication → Sign-in method." to "PROVIDER_DISABLED"
                    "ERROR_USER_DISABLED" ->
                        "This account has been disabled. Please contact support." to "USER_DISABLED"
                    else -> mapFallbackAuthMessage(rawMsg)
                }
            }

            is NoCredentialException -> {
                if (isDeveloperConsoleConfigError(rawMsg)) {
                    "Google Sign-In setup is incomplete: add this app's SHA-1 fingerprint in Firebase Console → Project Settings → Your apps." to "CONFIG_ERROR"
                } else {
                    "No Google account found on this device. Add a Google account in device Settings (or add this app's SHA-1 in Firebase Console) and try again." to "NO_GOOGLE_ACCOUNT"
                }
            }

            is GetCredentialProviderConfigurationException,
            is GetCredentialUnsupportedException ->
                "Google Play Services credential provider is unavailable on this device. Update Google Play Services and try again." to "PROVIDER_UNAVAILABLE"

            is GetCredentialInterruptedException ->
                "Google Sign-In was interrupted. Please try again." to "INTERRUPTED"

            else -> mapFallbackAuthMessage(rawMsg)
        }
    }

    private fun mapFallbackAuthMessage(msg: String): Pair<String, String> = when {
        isDeveloperConsoleConfigError(msg) ->
            "Google Sign-In setup is incomplete: add this app's SHA-1 fingerprint in Firebase Console → Project Settings → Your apps and enable Google Sign-In." to "CONFIG_ERROR"
        msg.contains("operation-not-allowed", ignoreCase = true) ||
            msg.contains("operation_not_allowed", ignoreCase = true) ||
            msg.contains("sign-in provider is disabled", ignoreCase = true) ->
            "This sign-in method is not enabled in Firebase Authentication yet. Enable Google Sign-In in Firebase Console." to "PROVIDER_DISABLED"
        msg.contains("network", ignoreCase = true) || msg.contains("internet", ignoreCase = true) ->
            "No internet connection. Please check your network and try again." to "NETWORK_ERROR"
        msg.contains("expired", ignoreCase = true) ->
            "This OTP has expired. Tap Resend OTP to get a fresh code." to "OTP_EXPIRED"
        msg.contains("too many", ignoreCase = true) || msg.contains("quota", ignoreCase = true) ->
            "Too many OTP requests. Please wait a few minutes and try again." to "TOO_MANY_ATTEMPTS"
        msg.contains("no credentials available", ignoreCase = true) ||
            msg.contains("cannot find a matching credential", ignoreCase = true) ->
            "No Google account found on this device. Add a Google account in device Settings and try again." to "NO_GOOGLE_ACCOUNT"
        msg.contains("app check", ignoreCase = true) || msg.contains("attestation", ignoreCase = true) ->
            "App verification failed. Please check your internet connection and try again." to "APP_CHECK_ERROR"
        msg.contains("recaptcha", ignoreCase = true) ||
            msg.contains("missing_client_identifier", ignoreCase = true) ||
            msg.contains("configuration_not_found", ignoreCase = true) ->
            "Phone verification is not enabled on this project. Please continue with Google Sign-In." to "RECAPTCHA_ERROR"
        else ->
            "Sign-in could not be completed right now. Please try again." to "AUTH_ERROR"
    }
}
