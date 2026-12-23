package com.example.util

import android.content.Context
import android.net.Uri
import com.example.data.AppTimestamp
import com.example.data.BharatConstants
import com.example.data.MonthlyAttendance
import com.example.data.SalaryRecord
import com.example.data.UserAccount
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LacBackupPayload(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val appName: String = "LAC",
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val ownerUid: String = "",
    val ownerName: String = "",
    val role: String = "",
    val languageCode: String = "en",
    val attendanceSheets: List<MonthlyAttendance> = emptyList(),
    val salaryRecords: List<SalaryRecord> = emptyList()
) {
    val totalAttendanceDays: Int
        get() = attendanceSheets.sumOf { it.dayStatuses.size }

    companion object {
        const val CURRENT_FORMAT_VERSION = 1
    }
}

data class BackupRestoreSummary(
    val restoredSheets: Int,
    val restoredSalaries: Int,
    val skippedSheets: Int
)

/**
 * Easy, zero-permission data backup & restore using Android Storage Access Framework (SAF).
 * Exports and imports a single readable JSON file containing attendance sheets, salary records,
 * and basic account settings without creating duplicate records.
 */
object BackupRestoreManager {

    private const val PREFS_NAME = "lac_backup_meta"
    private const val KEY_LAST_BACKUP_MS = "last_backup_ms"

    fun suggestedFileName(now: Date = Date()): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(now)
        return "LAC_backup_$stamp.json"
    }

    fun getLastBackupLabel(context: Context): String? {
        val ms = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_BACKUP_MS, 0L)
        if (ms <= 0L) return null
        return SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(ms))
    }

    fun recordLastBackupNow(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_BACKUP_MS, System.currentTimeMillis())
            .apply()
    }

    fun encodeBackup(
        account: UserAccount?,
        attendanceSheets: List<MonthlyAttendance>,
        salaryRecords: List<SalaryRecord>,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val dedupedSheets = AttendanceSheetEngine.deduplicateSheets(attendanceSheets)
        val root = JSONObject().apply {
            put("app", "LAC")
            put("formatVersion", LacBackupPayload.CURRENT_FORMAT_VERSION)
            put("exportedAtMillis", nowMillis)
            put("ownerUid", account?.userId.orEmpty())
            put("ownerName", account?.displayName.orEmpty())
            put("role", account?.role.orEmpty())
            put("languageCode", account?.languageCode?.ifBlank { "en" } ?: "en")
            put("attendanceSheets", JSONArray(AttendanceSheetEngine.encodeSheets(dedupedSheets)))
            put("salaryRecords", encodeSalaryRecords(salaryRecords))
        }
        return root.toString(2)
    }

    fun decodeBackup(rawJson: String?): Result<LacBackupPayload> {
        val clean = rawJson?.trim().orEmpty()
        if (clean.isBlank()) {
            return Result.failure(IllegalArgumentException("The selected backup file is empty."))
        }
        return runCatching {
            val root = JSONObject(clean)
            val appMarker = root.optString("app", "")
            val version = root.optInt("formatVersion", 0)
            if (version <= 0 || (appMarker.isNotBlank() && !appMarker.equals("LAC", ignoreCase = true))) {
                throw IllegalArgumentException("This file is not a valid LAC backup.")
            }
            val sheetsArr = root.optJSONArray("attendanceSheets") ?: JSONArray()
            val sheets = AttendanceSheetEngine.decodeSheets(sheetsArr.toString())
            val salaries = decodeSalaryRecords(root.optJSONArray("salaryRecords"))
            if (sheets.isEmpty() && salaries.isEmpty()) {
                throw IllegalArgumentException("This backup file does not contain any attendance or salary records.")
            }
            LacBackupPayload(
                formatVersion = version,
                appName = appMarker.ifBlank { "LAC" },
                exportedAtMillis = root.optLong("exportedAtMillis", 0L),
                ownerUid = root.optString("ownerUid", ""),
                ownerName = root.optString("ownerName", ""),
                role = root.optString("role", ""),
                languageCode = root.optString("languageCode", "en"),
                attendanceSheets = sheets,
                salaryRecords = salaries
            )
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { err ->
                val message = if (err is IllegalArgumentException && !err.message.isNullOrBlank()) {
                    err.message!!
                } else {
                    "Could not read backup file. Please pick a valid LAC JSON backup."
                }
                Result.failure(IllegalArgumentException(message, err))
            }
        )
    }

    fun writeBackupToUri(context: Context, uri: Uri, jsonContent: String): Result<Unit> = runCatching {
        val out = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("Could not open file to save backup.")
        out.use { stream ->
            stream.write(jsonContent.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
        recordLastBackupNow(context)
    }

    fun readBackupFromUri(context: Context, uri: Uri): Result<LacBackupPayload> {
        val textResult = runCatching {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Could not open the selected backup file.")
            input.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
        return textResult.fold(
            onSuccess = { decodeBackup(it) },
            onFailure = { Result.failure(IllegalStateException("Could not read the selected file. Please try again.", it)) }
        )
    }

    private fun encodeSalaryRecords(records: List<SalaryRecord>): JSONArray {
        val arr = JSONArray()
        records.distinctBy { "${it.contractorId}|${it.labourId}|${it.yearMonth}" }.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("labourId", r.labourId)
                    put("labourOwnerUid", r.labourOwnerUid)
                    put("labourName", r.labourName)
                    put("contractorId", r.contractorId)
                    put("contractorName", r.contractorName)
                    put("siteName", r.siteName)
                    put("yearMonth", r.yearMonth)
                    put("dailyWage", r.dailyWage)
                    put("daysPresent", r.daysPresent)
                    put("halfDays", r.halfDays)
                    put("overtimeHours", r.overtimeHours)
                    put("overtimeRate", r.overtimeRate)
                    put("bonus", r.bonus)
                    put("advance", r.advance)
                    put("deductions", r.deductions)
                    put("netPayable", r.netPayable)
                    put("status", r.status)
                    put("upiRef", r.upiRef)
                    put("paidDate", r.paidDate)
                    put("labourConfirmation", r.labourConfirmation)
                    put("disputeNote", r.disputeNote)
                    put("participantUids", JSONArray(r.participantUids))
                    put("updatedAtSec", r.updatedAt?.seconds ?: 0L)
                }
            )
        }
        return arr
    }

    private fun decodeSalaryRecords(arr: JSONArray?): List<SalaryRecord> {
        if (arr == null) return emptyList()
        val list = mutableListOf<SalaryRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val labourId = obj.optString("labourId", "").trim()
            val yearMonth = obj.optString("yearMonth", "").trim()
            if (labourId.isBlank() || yearMonth.isBlank()) continue
            val participants = mutableListOf<String>()
            obj.optJSONArray("participantUids")?.let { pArr ->
                for (j in 0 until pArr.length()) {
                    pArr.optString(j, "").takeIf { it.isNotBlank() }?.let { participants.add(it) }
                }
            }
            val dailyWage = obj.optInt("dailyWage", 0).coerceAtLeast(0)
            val daysPresent = obj.optInt("daysPresent", 0).coerceAtLeast(0)
            val halfDays = obj.optInt("halfDays", 0).coerceAtLeast(0)
            val otHours = obj.optDouble("overtimeHours", 0.0).let { if (it.isNaN() || it < 0.0) 0.0 else it }
            val otRate = obj.optInt("overtimeRate", 100).coerceAtLeast(0)
            val bonus = obj.optInt("bonus", 0).coerceAtLeast(0)
            val advance = obj.optInt("advance", 0).coerceAtLeast(0)
            val deductions = obj.optInt("deductions", 0).coerceAtLeast(0)
            val recomputedNet = BharatConstants.calculateNetPayable(
                dailyWage, daysPresent, halfDays, otHours, otRate, bonus, advance, deductions
            )
            val updatedSec = obj.optLong("updatedAtSec", 0L)
            list.add(
                SalaryRecord(
                    id = obj.optString("id", ""),
                    labourId = labourId,
                    labourOwnerUid = obj.optString("labourOwnerUid", ""),
                    labourName = obj.optString("labourName", ""),
                    contractorId = obj.optString("contractorId", ""),
                    contractorName = obj.optString("contractorName", ""),
                    siteName = obj.optString("siteName", ""),
                    yearMonth = yearMonth,
                    dailyWage = dailyWage,
                    daysPresent = daysPresent,
                    halfDays = halfDays,
                    overtimeHours = otHours,
                    overtimeRate = otRate,
                    bonus = bonus,
                    advance = advance,
                    deductions = deductions,
                    netPayable = obj.optInt("netPayable", recomputedNet).coerceAtLeast(0),
                    status = obj.optString("status", "PENDING"),
                    upiRef = obj.optString("upiRef", ""),
                    paidDate = obj.optString("paidDate", ""),
                    labourConfirmation = obj.optString("labourConfirmation", "AWAITING"),
                    disputeNote = obj.optString("disputeNote", ""),
                    participantUids = participants,
                    updatedAt = if (updatedSec > 0L) AppTimestamp(updatedSec, 0) else null
                )
            )
        }
        return list.distinctBy { "${it.contractorId}|${it.labourId}|${it.yearMonth}" }
    }
}
