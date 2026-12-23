package com.example.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

data class InstalledUpiApp(
    val packageName: String,
    val appName: String
)

enum class UpiPaymentStatus {
    SUCCESS,
    FAILURE,
    CANCELLED,
    PENDING
}

data class UpiPaymentResult(
    val status: UpiPaymentStatus,
    val txnRef: String = "",
    val approvalRef: String = "",
    val rawStatus: String = "",
    val userMessage: String = ""
)

/**
 * Play-Policy-compliant UPI app detection, targeted launch, and NPCI response parsing.
 * - Uses declared `<queries>` in `AndroidManifest.xml` (no QUERY_ALL_PACKAGES).
 * - Never fakes server unlock from client-side UPI results; used strictly for clear UI feedback.
 */
object UpiPaymentHelper {

    const val PHONEPE_PACKAGE = "com.phonepe.app"

    private val preferredPackageOrder = mapOf(
        PHONEPE_PACKAGE to 0,                          // PhonePe
        "com.google.android.apps.nbu.paisa.user" to 1, // Google Pay
        "net.one97.paytm" to 2,                        // Paytm
        "in.org.npci.upiapp" to 3,                     // BHIM
        "in.amazon.mShop.android.shopping" to 4,       // Amazon Pay
        "com.whatsapp" to 5                            // WhatsApp Pay
    )

    private val friendlyNames = mapOf(
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "com.phonepe.app" to "PhonePe",
        "net.one97.paytm" to "Paytm",
        "in.org.npci.upiapp" to "BHIM UPI",
        "in.amazon.mShop.android.shopping" to "Amazon Pay",
        "com.whatsapp" to "WhatsApp Pay"
    )

    /**
     * Queries installed Android apps capable of handling `upi://pay` links.
     * Returns a deduplicated list sorted with popular Indian UPI apps first.
     */
    fun detectInstalledUpiApps(context: Context): List<InstalledUpiApp> {
        val probeIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("upi://pay?pa=probe@upi&pn=LAC&am=1&cu=INR")
        )
        val pm = context.packageManager
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    probeIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrDefault(emptyList())

        val byPackage = LinkedHashMap<String, InstalledUpiApp>()
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName?.trim().orEmpty()
            if (pkg.isBlank() || pkg == context.packageName) continue
            if (byPackage.containsKey(pkg)) continue
            val label = friendlyNames[pkg]
                ?: runCatching { info.loadLabel(pm).toString().trim() }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                ?: pkg
            byPackage[pkg] = InstalledUpiApp(packageName = pkg, appName = label)
        }

        return byPackage.values.sortedWith(
            compareBy<InstalledUpiApp> { preferredPackageOrder[it.packageName] ?: 100 }
                .thenBy { it.appName.lowercase() }
        )
    }

    fun buildWageUpiUri(
        upiId: String,
        payeeName: String,
        amountInr: Int,
        note: String
    ): String {
        val safeAmount = amountInr.coerceAtLeast(1)
        return Uri.Builder()
            .scheme("upi")
            .authority("pay")
            .appendQueryParameter("pa", upiId.trim())
            .appendQueryParameter("pn", payeeName.trim().ifBlank { "Worker" }.take(50))
            .appendQueryParameter("am", "$safeAmount.00")
            .appendQueryParameter("cu", "INR")
            .appendQueryParameter("tn", note.trim().ifBlank { "LAC Wage Payment" }.take(60))
            .build()
            .toString()
    }

    /**
     * Builds a `upi://pay` Intent optionally pinned to a specific installed UPI app package.
     */
    fun buildAppTargetedUpiIntent(upiUri: String, packageName: String? = null): Intent {
        return Intent(Intent.ACTION_VIEW, Uri.parse(upiUri.trim())).apply {
            if (!packageName.isNullOrBlank()) {
                setPackage(packageName.trim())
            }
        }
    }

    /**
     * Parses standard NPCI UPI intent callback results into SUCCESS / FAILURE / PENDING / CANCELLED
     * with plain-language user messages.
     */
    fun parseUpiActivityResult(resultCode: Int, data: Intent?): UpiPaymentResult {
        val responseStr = data?.getStringExtra("response")?.trim().orEmpty()
        val directStatus = data?.getStringExtra("Status")
            ?: data?.getStringExtra("status")
            ?: ""

        if (responseStr.isBlank() && directStatus.isBlank()) {
            return if (resultCode == Activity.RESULT_CANCELED) {
                UpiPaymentResult(
                    status = UpiPaymentStatus.CANCELLED,
                    userMessage = "Payment was cancelled. You can try again anytime."
                )
            } else {
                UpiPaymentResult(
                    status = UpiPaymentStatus.PENDING,
                    userMessage = "Waiting for UPI confirmation. Tap Check Status after completing payment."
                )
            }
        }

        return parseUpiResponseString(
            response = responseStr.ifBlank { "Status=$directStatus" },
            resultCode = resultCode
        )
    }

    /**
     * Pure parser for NPCI key=value response strings (e.g. `txnId=...&Status=SUCCESS&txnRef=...`).
     */
    fun parseUpiResponseString(
        response: String,
        resultCode: Int = Activity.RESULT_OK
    ): UpiPaymentResult {
        val params = mutableMapOf<String, String>()
        response.split("&").forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                val key = part.substring(0, idx).trim().lowercase()
                val value = Uri.decode(part.substring(idx + 1).trim())
                params[key] = value
            }
        }

        val rawStatus = (params["status"] ?: "").trim()
        val txnRef = (params["txnref"] ?: params["txnid"] ?: "").trim()
        val approvalRef = (params["approvalrefno"] ?: "").trim()

        return when (rawStatus.uppercase()) {
            "SUCCESS", "SUCCESSFUL" -> UpiPaymentResult(
                status = UpiPaymentStatus.SUCCESS,
                txnRef = txnRef,
                approvalRef = approvalRef,
                rawStatus = rawStatus,
                userMessage = if (txnRef.isNotBlank()) {
                    "UPI payment completed! Reference: $txnRef. Save it to the salary record below."
                } else {
                    "UPI payment completed! Enter the UTR / reference number to save the salary receipt."
                }
            )
            "SUBMITTED", "PENDING" -> UpiPaymentResult(
                status = UpiPaymentStatus.PENDING,
                txnRef = txnRef,
                approvalRef = approvalRef,
                rawStatus = rawStatus,
                userMessage = "Your UPI payment is pending bank confirmation. Save the UTR reference once it succeeds."
            )
            "FAILURE", "FAILED", "DECLINED" -> UpiPaymentResult(
                status = UpiPaymentStatus.FAILURE,
                txnRef = txnRef,
                approvalRef = approvalRef,
                rawStatus = rawStatus,
                userMessage = "UPI payment failed. No amount was sent — please retry or choose another UPI app."
            )
            "CANCELLED", "CANCELED", "ABORTED" -> UpiPaymentResult(
                status = UpiPaymentStatus.CANCELLED,
                txnRef = txnRef,
                approvalRef = approvalRef,
                rawStatus = rawStatus,
                userMessage = "Payment was cancelled. You can retry whenever you are ready."
            )
            else -> if (resultCode == Activity.RESULT_CANCELED) {
                UpiPaymentResult(
                    status = UpiPaymentStatus.CANCELLED,
                    txnRef = txnRef,
                    approvalRef = approvalRef,
                    rawStatus = rawStatus,
                    userMessage = "Payment was cancelled. You can try again anytime."
                )
            } else {
                UpiPaymentResult(
                    status = UpiPaymentStatus.PENDING,
                    txnRef = txnRef,
                    approvalRef = approvalRef,
                    rawStatus = rawStatus,
                    userMessage = "Check your UPI app for the final status, then save the UTR reference if paid."
                )
            }
        }
    }
}
