package com.example.data

import android.app.Activity
import android.content.Context
import androidx.annotation.Keep
import com.example.firebase.MitrFirebase
import com.example.util.AppDomainException
import com.example.util.AppErrorCode
import com.example.util.AppLogger
import com.example.util.NetworkMonitor
import com.razorpay.Checkout
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

@Keep
data class WagePaymentOrder(
    val orderId: String = "",
    val keyId: String = "",
    val amountPaise: Int = 0,
    val currency: String = "INR",
    val payeeName: String = "LAC",
    val receipt: String = "",
    val reused: Boolean = false
)

@Keep
data class WagePaymentRecord(
    val orderId: String = "",
    val status: String = "PENDING", // PENDING | PAID | FAILED | REFUNDED
    val amountInr: Double = 0.0,
    val purpose: String = "WAGE_PAYMENT",
    val razorpayPaymentId: String = "",
    val failureReason: String = "",
    val salaryRecordId: String = "",
    val hireId: String = "",
    val updatedAtMs: Long = 0L
)

/**
 * Repository for real-world Contractor-to-Labourer wage payments via Razorpay Android SDK.
 * - Preloads Razorpay Checkout early so checkout opens quickly when the user taps Pay.
 * - Orders are created exclusively by `createWagePaymentOrder` (asia-south1).
 * - Immediately after Checkout succeeds, `verifyWagePayment` verifies HMAC-SHA256 server-side
 *   for sub-second confirmed PAID status, while `wageRazorpayWebhook` serves as the async fallback.
 * - `refreshWagePaymentStatus` lets users manually re-check any PENDING order on demand.
 * - The app also observes `payments/{orderId}` live via Firestore snapshot listener.
 */
class WagePaymentRepository(
    context: Context,
    private val isOnlineCheck: () -> Boolean = {
        NetworkMonitor.isNetworkAvailable(context.applicationContext)
    }
) {
    private val appContext = context.applicationContext

    companion object {
        private val checkoutPreloaded = AtomicBoolean(false)
        private const val CHECKOUT_THEME_HEX = "#5B2C98"
        private const val CHECKOUT_TIMEOUT_SECONDS = 300

        /**
         * Normalizes Indian phone numbers to a clean 10-digit string for Razorpay prefill,
         * or returns empty if malformed so Checkout never rejects the prefill payload.
         */
        fun sanitizePrefillPhone(raw: String): String {
            val digits = raw.filter { it.isDigit() }
            return when {
                digits.length == 10 && digits[0] in '6'..'9' -> digits
                digits.length == 12 && digits.startsWith("91") && digits[2] in '6'..'9' -> digits.substring(2)
                digits.length == 11 && digits.startsWith("0") && digits[1] in '6'..'9' -> digits.substring(1)
                else -> ""
            }
        }
    }

    /** Warms up Razorpay Checkout web assets ahead of time on real devices so opening Checkout feels instant. */
    fun preloadCheckout() {
        if (com.example.notifications.MitrFirebaseMessagingService.isSharedEmulatorDevice()) {
            return
        }
        if (checkoutPreloaded.compareAndSet(false, true)) {
            runCatching {
                Checkout.preload(appContext)
            }.onFailure { err ->
                checkoutPreloaded.set(false)
                AppLogger.logException("WagePaymentRepo", "preloadCheckout", err)
            }
        }
    }

    suspend fun createWageOrder(
        amountInr: Int,
        labourId: String,
        labourOwnerUid: String,
        salaryRecordId: String = "",
        hireId: String = "",
        purpose: String = "WAGE_PAYMENT"
    ): Result<WagePaymentOrder> {
        // Payments must NEVER be queued offline: verify connectivity before creating any order.
        if (!isOnlineCheck()) {
            return Result.failure(
                AppDomainException(AppErrorCode.PAYMENT_NO_INTERNET, "NO_INTERNET_FOR_PAYMENT")
            )
        }
        return runCatching {
            require(amountInr in 1..100_000) { "Enter a valid amount between ₹1 and ₹1,00,000." }
            val payload = hashMapOf<String, Any>(
                "amountInr" to amountInr,
                "labourId" to labourId,
                "labourOwnerUid" to labourOwnerUid,
                "salaryRecordId" to salaryRecordId,
                "hireId" to hireId,
                "purpose" to purpose
            )
            val result = MitrFirebase.functions()
                .getHttpsCallable("createWagePaymentOrder")
                .call(payload)
                .await()
            @Suppress("UNCHECKED_CAST")
            val data = result.data as? Map<String, Any?> ?: error("Empty order response")
            WagePaymentOrder(
                orderId = data["orderId"]?.toString().orEmpty(),
                keyId = data["keyId"]?.toString().orEmpty(),
                amountPaise = (data["amountPaise"] as? Number)?.toInt() ?: (amountInr * 100),
                currency = data["currency"]?.toString().orEmpty().ifBlank { "INR" },
                payeeName = "LAC",
                receipt = data["receipt"]?.toString().orEmpty(),
                reused = (data["reused"] as? Boolean) ?: false
            ).also {
                require(it.orderId.isNotBlank() && it.keyId.isNotBlank()) { "Order setup incomplete." }
            }
        }.recoverCatching { err ->
            throw mapPaymentFnError("createWageOrder", err)
        }
    }

    /**
     * Immediately verifies Razorpay Checkout's cryptographic signature on the server
     * for sub-second real-time payment confirmation.
     */
    suspend fun verifyWagePayment(
        orderId: String,
        razorpayPaymentId: String,
        razorpaySignature: String
    ): Result<WagePaymentRecord> {
        if (!isOnlineCheck()) {
            return Result.failure(
                AppDomainException(AppErrorCode.PAYMENT_NO_INTERNET, "NO_INTERNET_FOR_PAYMENT")
            )
        }
        return runCatching {
            val payload = hashMapOf<String, Any>(
                "orderId" to orderId,
                "razorpayPaymentId" to razorpayPaymentId,
                "razorpaySignature" to razorpaySignature
            )
            val result = MitrFirebase.functions()
                .getHttpsCallable("verifyWagePayment")
                .call(payload)
                .await()
            @Suppress("UNCHECKED_CAST")
            val data = result.data as? Map<String, Any?> ?: error("Empty verify response")
            mapToPaymentRecord(orderId, data)
        }.recoverCatching { err ->
            throw mapPaymentFnError("verifyWagePayment($orderId)", err)
        }
    }

    /**
     * Forces an authoritative server check against Razorpay API for an order stuck in PENDING.
     */
    suspend fun refreshWagePaymentStatus(orderId: String): Result<WagePaymentRecord> {
        if (!isOnlineCheck()) {
            return Result.failure(
                AppDomainException(AppErrorCode.PAYMENT_NO_INTERNET, "NO_INTERNET_FOR_PAYMENT")
            )
        }
        return runCatching {
            val result = MitrFirebase.functions()
                .getHttpsCallable("refreshWagePaymentStatus")
                .call(hashMapOf("orderId" to orderId))
                .await()
            @Suppress("UNCHECKED_CAST")
            val data = result.data as? Map<String, Any?> ?: error("Empty status response")
            mapToPaymentRecord(orderId, data)
        }.recoverCatching { err ->
            throw mapPaymentFnError("refreshWagePaymentStatus($orderId)", err)
        }
    }

    private fun mapPaymentFnError(action: String, err: Throwable): Throwable {
        val fnCode = (err as? com.google.firebase.functions.FirebaseFunctionsException)?.code
        if (fnCode == com.google.firebase.functions.FirebaseFunctionsException.Code.NOT_FOUND) {
            AppLogger.w("WagePaymentRepo", "$action endpoint not deployed in asia-south1 yet.")
            return IllegalStateException("PAYMENT_SERVICE_NOT_DEPLOYED", err)
        }
        AppLogger.logException("WagePaymentRepo", action, err)
        return err
    }

    /**
     * Launches Razorpay Android Checkout with UPI (GPay / PhonePe / Paytm), Cards, NetBanking & Wallets.
     * Note: SDK callback triggers server verification (`verifyWagePayment`) for instant confirmation;
     * final status is ALWAYS verified server-side.
     */
    fun launchRazorpayCheckout(
        activity: Activity,
        order: WagePaymentOrder,
        description: String,
        userEmail: String = "",
        userPhone: String = ""
    ): Result<Unit> {
        if (!isOnlineCheck()) {
            return Result.failure(
                AppDomainException(AppErrorCode.PAYMENT_NO_INTERNET, "NO_INTERNET_FOR_PAYMENT")
            )
        }
        return runCatching {
            preloadCheckout()
            val checkout = Checkout()
            checkout.setKeyID(order.keyId)
            val cleanPhone = sanitizePrefillPhone(userPhone)
            val cleanEmail = userEmail.trim().takeIf { it.contains("@") && it.contains(".") }.orEmpty()

            val options = JSONObject().apply {
                put("name", "LAC")
                put("description", description.take(120))
                put("order_id", order.orderId)
                put("currency", order.currency)
                put("amount", order.amountPaise)
                put("timeout", CHECKOUT_TIMEOUT_SECONDS)
                put("send_sms_hash", true)
                put("theme", JSONObject().apply {
                    put("color", CHECKOUT_THEME_HEX)
                })
                put("retry", JSONObject().apply {
                    put("enabled", true)
                    put("max_count", 3)
                })
                put("method", JSONObject().apply {
                    put("upi", true)
                    put("card", true)
                    put("netbanking", true)
                    put("wallet", true)
                })
                if (cleanEmail.isNotBlank() || cleanPhone.isNotBlank()) {
                    put("prefill", JSONObject().apply {
                        if (cleanEmail.isNotBlank()) put("email", cleanEmail)
                        if (cleanPhone.isNotBlank()) put("contact", cleanPhone)
                    })
                }
                put("readonly", JSONObject().apply {
                    put("email", false)
                    put("contact", false)
                })
            }
            checkout.open(activity, options)
        }.onFailure { err ->
            AppLogger.logException("WagePaymentRepo", "launchRazorpayCheckout", err)
        }
    }

    fun observePaymentOrder(orderId: String): Flow<WagePaymentRecord?> = callbackFlow {
        if (orderId.isBlank()) {
            trySend(null)
            close()
            return@callbackFlow
        }
        val reg = MitrFirebase.firestore(appContext)
            .collection("payments")
            .document(orderId)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    AppLogger.logException("WagePaymentRepo", "observePaymentOrder($orderId)", err)
                    return@addSnapshotListener
                }
                if (snap == null || !snap.exists()) {
                    trySend(null)
                    return@addSnapshotListener
                }
                trySend(
                    WagePaymentRecord(
                        orderId = snap.getString("orderId").orEmpty().ifBlank { snap.id },
                        status = snap.getString("status").orEmpty().ifBlank { "PENDING" },
                        amountInr = (snap.get("amountInr") as? Number)?.toDouble() ?: 0.0,
                        purpose = snap.getString("purpose").orEmpty(),
                        razorpayPaymentId = snap.getString("razorpayPaymentId").orEmpty(),
                        failureReason = snap.getString("failureReason").orEmpty(),
                        salaryRecordId = snap.getString("salaryRecordId").orEmpty(),
                        hireId = snap.getString("hireId").orEmpty(),
                        updatedAtMs = snap.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                    )
                )
            }
        awaitClose { reg.remove() }
    }

    private fun mapToPaymentRecord(fallbackOrderId: String, data: Map<String, Any?>): WagePaymentRecord =
        WagePaymentRecord(
            orderId = data["orderId"]?.toString().orEmpty().ifBlank { fallbackOrderId },
            status = data["status"]?.toString().orEmpty().ifBlank { "PENDING" },
            amountInr = (data["amountInr"] as? Number)?.toDouble() ?: 0.0,
            purpose = data["purpose"]?.toString().orEmpty().ifBlank { "WAGE_PAYMENT" },
            razorpayPaymentId = data["razorpayPaymentId"]?.toString().orEmpty(),
            failureReason = data["failureReason"]?.toString().orEmpty(),
            salaryRecordId = data["salaryRecordId"]?.toString().orEmpty(),
            hireId = data["hireId"]?.toString().orEmpty(),
            updatedAtMs = (data["updatedAtMs"] as? Number)?.toLong() ?: System.currentTimeMillis()
        )
}
