package com.example.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.data.BharatConstants
import com.example.data.PlatformTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object IntentAndPdfUtils {

    fun openDialer(context: Context, phoneNumber: String) {
        val clean = phoneNumber.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean"))
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "No dialer app found", Toast.LENGTH_SHORT).show()
        }
    }

    fun openWhatsAppChat(context: Context, phoneNumber: String, message: String = "") {
        val digits = phoneNumber.filter { it.isDigit() }
        val intl = if (digits.length == 10) "91$digits" else digits
        val url = if (message.isBlank()) {
            "https://wa.me/$intl"
        } else {
            "https://wa.me/$intl?text=${Uri.encode(message)}"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            shareText(context, message.ifBlank { "Contact: +$intl" })
        }
    }

    fun shareSalarySlipWhatsApp(context: Context, slipText: String) {
        val waIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            `package` = "com.whatsapp"
            putExtra(Intent.EXTRA_TEXT, slipText)
        }
        try {
            context.startActivity(waIntent)
        } catch (_: Exception) {
            shareText(context, slipText)
        }
    }

    fun shareText(context: Context, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "Share Salary Slip"))
    }

    fun openUpiPayment(
        context: Context,
        upiId: String,
        payeeName: String,
        amountInr: Int,
        monthLabel: String,
        preferredPackageName: String? = null
    ): Boolean {
        val cleanUpi = upiId.trim()
        val installedApps = UpiPaymentHelper.detectInstalledUpiApps(context)
        if (installedApps.isEmpty()) {
            copyToClipboard(context, "UPI ID", cleanUpi)
            Toast.makeText(
                context,
                "No UPI app found on this device. UPI ID copied: $cleanUpi",
                Toast.LENGTH_LONG
            ).show()
            return false
        }

        val uri = Uri.Builder()
            .scheme("upi")
            .authority("pay")
            .appendQueryParameter("pa", cleanUpi)
            .appendQueryParameter("pn", payeeName.trim())
            .appendQueryParameter("am", amountInr.toString())
            .appendQueryParameter("cu", "INR")
            .appendQueryParameter("tn", "Salary $monthLabel")
            .build()

        val targetPackage = preferredPackageName?.takeIf { pkg ->
            installedApps.any { it.packageName == pkg }
        } ?: if (installedApps.size == 1) installedApps.first().packageName else null

        val intent = UpiPaymentHelper.buildAppTargetedUpiIntent(uri.toString(), targetPackage)
        return try {
            if (targetPackage != null) {
                context.startActivity(intent)
            } else {
                context.startActivity(Intent.createChooser(intent, "Pay via UPI App"))
            }
            true
        } catch (_: Exception) {
            copyToClipboard(context, "UPI ID", cleanUpi)
            Toast.makeText(
                context,
                "No UPI app found on this device. UPI ID copied: $cleanUpi",
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    fun buildSalarySlipText(
        workerName: String,
        siteName: String,
        monthLabel: String,
        dailyWage: Int,
        daysPresent: Int,
        halfDays: Int,
        otHours: Double,
        otRate: Int,
        bonus: Int,
        advance: Int,
        deductions: Int,
        netPayable: Int,
        status: String = "PENDING",
        upiRef: String = ""
    ): String {
        val basePay = daysPresent * dailyWage
        val halfPay = Math.round(halfDays * (dailyWage / 2.0)).toInt()
        val otPay = Math.round(otHours * otRate).toInt()
        return buildString {
            appendLine("*LAC*")
            appendLine("*SALARY SLIP — $monthLabel*")
            appendLine("━━━━━━━━━━━━━━━━━━━━")
            appendLine("Worker: $workerName")
            if (siteName.isNotBlank()) appendLine("Site: $siteName")
            appendLine("Daily Wage: ${BharatConstants.formatInr(dailyWage)}")
            appendLine("• Present: $daysPresent days = ${BharatConstants.formatInr(basePay)}")
            appendLine("• Half-Days: $halfDays days = ${BharatConstants.formatInr(halfPay)}")
            appendLine("• Overtime: ${"%.1f".format(otHours)} hrs × ₹$otRate = ${BharatConstants.formatInr(otPay)}")
            if (bonus > 0) appendLine("• Bonus: +${BharatConstants.formatInr(bonus)}")
            if (advance > 0) appendLine("• Advance: -${BharatConstants.formatInr(advance)}")
            if (deductions > 0) appendLine("• Deductions: -${BharatConstants.formatInr(deductions)}")
            appendLine("━━━━━━━━━━━━━━━━━━━━")
            appendLine("*NET PAYABLE: ${BharatConstants.formatInr(netPayable)}*")
            appendLine("Status: $status")
            if (upiRef.isNotBlank()) appendLine("UPI Ref: $upiRef")
            appendLine("\nNote: Payments happen inside your UPI app, not inside LAC.")
        }
    }

    suspend fun generateAndShareSalaryPdf(
        context: Context,
        workerName: String,
        siteName: String,
        monthLabel: String,
        dailyWage: Int,
        daysPresent: Int,
        halfDays: Int,
        otHours: Double,
        otRate: Int,
        bonus: Int,
        advance: Int,
        deductions: Int,
        netPayable: Int,
        status: String = "PENDING",
        upiRef: String = ""
    ) {
        val uriResult = withContext(Dispatchers.IO) {
        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = doc.startPage(pageInfo)
        val canvas = page.canvas

        // Mitr Dark Navy & Warm Orange Header Banner
        val navyPaint = Paint().apply { color = Color.parseColor("#131921") }
        val saffronPaint = Paint().apply { color = Color.parseColor("#FF9900") }
        val greenPaint = Paint().apply { color = Color.parseColor("#067D62") }
        val creamPaint = Paint().apply { color = Color.parseColor("#FFFFFF") }

        canvas.drawRect(0f, 0f, 595f, 842f, creamPaint)
        canvas.drawRect(0f, 0f, 595f, 115f, navyPaint)
        canvas.drawRect(0f, 115f, 595f, 123f, saffronPaint)

        val titlePaint = Paint().apply {
            color = Color.WHITE
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        val subPaint = Paint().apply {
            color = Color.parseColor("#FFD9A0")
            textSize = 14f
            isAntiAlias = true
        }
        canvas.drawText("LAC", 40f, 56f, titlePaint)
        canvas.drawText("Verified Labour Salary Slip  •  $monthLabel", 40f, 86f, subPaint)

        val labelPaint = Paint().apply {
            color = Color.parseColor("#52586B")
            textSize = 14f
            isAntiAlias = true
        }
        val valuePaint = Paint().apply {
            color = Color.parseColor("#1A1D2B")
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        val linePaint = Paint().apply {
            color = Color.parseColor("#E7D8C0")
            strokeWidth = 1.5f
        }

        var y = 170f
        canvas.drawText("Worker Name:", 40f, y, labelPaint)
        canvas.drawText(workerName, 200f, y, valuePaint)
        y += 28f
        canvas.drawText("Site / Project:", 40f, y, labelPaint)
        canvas.drawText(siteName.ifBlank { "Construction Site" }, 200f, y, valuePaint)
        y += 28f
        canvas.drawText("Salary Month:", 40f, y, labelPaint)
        canvas.drawText(monthLabel, 200f, y, valuePaint)
        y += 28f
        canvas.drawText("Payment Status:", 40f, y, labelPaint)
        canvas.drawText(if (upiRef.isNotBlank()) "$status (Ref: $upiRef)" else status, 200f, y, valuePaint)

        y += 30f
        canvas.drawLine(40f, y, 555f, y, linePaint)
        y += 35f

        val basePay = daysPresent * dailyWage
        val halfPay = Math.round(halfDays * (dailyWage / 2.0)).toInt()
        val otPay = Math.round(otHours * otRate).toInt()

        val rows = listOf(
            "Daily Wage Rate" to BharatConstants.formatInr(dailyWage),
            "Days Present ($daysPresent × ₹$dailyWage)" to BharatConstants.formatInr(basePay),
            "Half-Days ($halfDays × ₹${dailyWage / 2})" to BharatConstants.formatInr(halfPay),
            "Overtime (${"%.1f".format(otHours)} hrs × ₹$otRate)" to BharatConstants.formatInr(otPay),
            "Bonus" to "+ ${BharatConstants.formatInr(bonus)}",
            "Advance Taken" to "- ${BharatConstants.formatInr(advance)}",
            "Other Deductions" to "- ${BharatConstants.formatInr(deductions)}"
        )

        rows.forEach { (label, amount) ->
            canvas.drawText(label, 40f, y, labelPaint)
            canvas.drawText(amount, 420f, y, valuePaint)
            y += 30f
        }

        y += 15f
        canvas.drawRect(36f, y, 559f, y + 60f, greenPaint)
        val netLabel = Paint().apply {
            color = Color.WHITE
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        canvas.drawText("NET PAYABLE", 56f, y + 37f, netLabel)
        canvas.drawText(BharatConstants.formatInr(netPayable), 390f, y + 37f, netLabel)

        y += 105f
        val notePaint = Paint().apply {
            color = Color.parseColor("#52586B")
            textSize = 11.5f
            isAntiAlias = true
        }
        canvas.drawText(
            "Disclaimer: LAC opens your UPI app. Payments happen in your UPI app, not inside this app.",
            40f, y, notePaint
        )
        canvas.drawText(
            "Generated with LAC",
            40f, y + 20f, notePaint
        )

        doc.finishPage(page)

        try {
            val dir = File(context.cacheDir, "salary_slips").apply { mkdirs() }
            val safeName = workerName.replace(Regex("[^a-zA-Z0-9]"), "_").take(24)
            val file = File(dir, "Salary_${safeName}_${monthLabel.replace(" ", "_")}.pdf")
            FileOutputStream(file).use { doc.writeTo(it) }
            doc.close()

            Result.success(
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            )
        } catch (e: Exception) {
            doc.close()
            Result.failure(e)
        }
        }
        uriResult.onSuccess { uri ->
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Salary Slip - $workerName ($monthLabel)")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share / Save PDF Salary Slip"))
        }.onFailure { e ->
            Toast.makeText(context, "Could not export PDF: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    fun generateAndShareTransactionStatement(context: Context, transactions: List<PlatformTransaction>, title: String = "Transaction Statement") {
        val sb = StringBuilder()
        sb.append("========================================\n")
        sb.append("  LAC — Transaction Statement \n")
        sb.append("========================================\n\n")
        sb.append("Title: $title\n")
        sb.append("Generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())}\n")
        sb.append("Total Transactions: ${transactions.size}\n\n")

        var totalAmount = 0
        transactions.forEach { tx ->
            totalAmount += tx.amount
            sb.append("ID: ${tx.transactionId}\n")
            sb.append("Date: ${tx.createdAt?.toDate()?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(it) } ?: "Recent"}\n")
            sb.append("Job: ${tx.jobTitle.ifBlank { "General Payment" }}\n")
            sb.append("Payer: ${tx.payerName} -> Receiver: ${tx.receiverName}\n")
            sb.append("Amount: ₹${tx.amount} (${tx.method}) [${tx.status}]\n")
            sb.append("----------------------------------------\n")
        }
        sb.append("\nTOTAL VOLUME: ₹$totalAmount\n")
        sb.append("========================================\n")

        shareText(context, sb.toString())
    }
}
