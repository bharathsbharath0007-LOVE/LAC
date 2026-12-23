package com.example.util

import android.content.Context
import android.content.SharedPreferences
import com.example.data.AppTimestamp
import com.example.data.AttendanceStatus
import com.example.data.BharatConstants
import com.example.data.MonthlyAttendance
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent local mirror + deterministic pure helpers for Calendar Attendance.
 *
 * Guarantees:
 * - Immediate optimistic updates (zero UI lag when tapping calendar dates).
 * - Survives app restarts even offline or before Firestore finishes hydrating.
 * - Strict deduplication per (contractorId, labourId, yearMonth) so edits never create duplicates.
 * - Exact date validation (clamping day to 1..daysInMonth) and true key removal on Clear/Undo.
 */
object AttendanceSheetEngine {

    /**
     * Canonical key uniquely identifying one worker's attendance sheet for a contractor and month.
     */
    fun sheetKey(contractorId: String, labourId: String, yearMonth: String): String =
        "${contractorId.trim()}|${labourId.trim()}|${yearMonth.trim()}"

    /**
     * Validates and zero-pads a day key for the given YYYY-MM month.
     * Returns null if yearMonth is invalid or dayNumber is outside 1..daysInMonth(yearMonth).
     */
    fun validateDayKey(yearMonth: String, rawDayKey: String): String? {
        val cleanMonth = yearMonth.trim()
        if (!Regex("^\\d{4}-\\d{2}$").matches(cleanMonth)) return null
        val monthNum = cleanMonth.substring(5, 7).toIntOrNull() ?: return null
        if (monthNum !in 1..12) return null
        val dayNum = rawDayKey.trim().toIntOrNull() ?: return null
        val maxDay = BharatConstants.daysInMonth(cleanMonth)
        if (dayNum !in 1..maxDay) return null
        return dayNum.toString().padStart(2, '0')
    }

    /**
     * Clamps any day key into the valid range 1..daysInMonth(yearMonth).
     */
    fun clampDayKey(yearMonth: String, rawDayKey: String): String {
        val maxDay = BharatConstants.daysInMonth(yearMonth).coerceAtLeast(28)
        val dayNum = (rawDayKey.trim().toIntOrNull() ?: 1).coerceIn(1, maxDay)
        return dayNum.toString().padStart(2, '0')
    }

    /**
     * Deduplicates a list of sheets by (contractorId, labourId, yearMonth).
     * When legacy duplicate documents exist, keeps the most recently updated document as primary
     * and preserves any non-conflicting day entries from older sheets so zero history is lost.
     */
    fun deduplicateSheets(sheets: List<MonthlyAttendance>): List<MonthlyAttendance> {
        if (sheets.size <= 1) return sheets
        val grouped = linkedMapOf<String, MutableList<MonthlyAttendance>>()
        sheets.forEach { sheet ->
            val key = sheetKey(sheet.contractorId, sheet.labourId, sheet.yearMonth)
            grouped.getOrPut(key) { mutableListOf() }.add(sheet)
        }
        return grouped.values.map { group ->
            if (group.size == 1) return@map group.first()
            val sorted = group.sortedByDescending { it.updatedAt?.seconds ?: 0L }
            val newest = sorted.first()
            val mergedStatuses = LinkedHashMap<String, String>()
            val mergedOvertime = LinkedHashMap<String, Double>()
            val mergedCheckIns = LinkedHashMap<String, String>()
            val mergedCheckOuts = LinkedHashMap<String, String>()
            val mergedSites = LinkedHashMap<String, String>()
            // Apply oldest -> newest so newest always wins on conflicts
            sorted.asReversed().forEach { s ->
                mergedStatuses.putAll(s.dayStatuses)
                mergedOvertime.putAll(s.dayOvertime)
                mergedCheckIns.putAll(s.dayCheckIns)
                mergedCheckOuts.putAll(s.dayCheckOuts)
                mergedSites.putAll(s.daySites)
            }
            newest.copy(
                dayStatuses = mergedStatuses,
                dayOvertime = mergedOvertime,
                dayCheckIns = mergedCheckIns,
                dayCheckOuts = mergedCheckOuts,
                daySites = mergedSites
            )
        }
    }

    /**
     * Applies an exact-date update or removal (when newStatus == null) to a sheet in place.
     */
    fun applyDayMutation(
        sheet: MonthlyAttendance,
        dayKey: String,
        newStatus: AttendanceStatus?,
        newOvertimeHours: Double
    ): MonthlyAttendance {
        val safeDay = validateDayKey(sheet.yearMonth, dayKey)
            ?: clampDayKey(sheet.yearMonth, dayKey)
        val nextStatuses = LinkedHashMap(sheet.dayStatuses)
        val nextOvertime = LinkedHashMap(sheet.dayOvertime)
        if (newStatus == null) {
            nextStatuses.remove(safeDay)
            nextOvertime.remove(safeDay)
        } else {
            nextStatuses[safeDay] = newStatus.name
            val safeOt = newOvertimeHours.coerceIn(0.0, 24.0)
            if (safeOt > 0.0) {
                nextOvertime[safeDay] = safeOt
            } else {
                nextOvertime.remove(safeDay)
            }
        }
        return sheet.copy(
            dayStatuses = nextStatuses,
            dayOvertime = nextOvertime,
            updatedAt = AppTimestamp.now()
        )
    }

    /**
     * Merges remote Firestore sheets with local optimistic/cached sheets without losing
     * recent local edits or creating duplicate entries.
     */
    fun mergeRemoteAndLocal(
        remote: List<MonthlyAttendance>,
        localOverrides: Map<String, MonthlyAttendance>,
        persistedCache: List<MonthlyAttendance>
    ): List<MonthlyAttendance> {
        val base = if (remote.isNotEmpty()) {
            deduplicateSheets(remote)
        } else {
            deduplicateSheets(persistedCache)
        }
        val byKey = LinkedHashMap<String, MonthlyAttendance>()
        base.forEach { sheet ->
            byKey[sheetKey(sheet.contractorId, sheet.labourId, sheet.yearMonth)] = sheet
        }
        // Keep any cached sheet that hasn't arrived from remote yet (e.g., created offline)
        if (remote.isNotEmpty() && persistedCache.isNotEmpty()) {
            persistedCache.forEach { cached ->
                val k = sheetKey(cached.contractorId, cached.labourId, cached.yearMonth)
                if (!byKey.containsKey(k)) {
                    byKey[k] = cached
                }
            }
        }
        // Apply active in-flight optimistic overrides on top
        localOverrides.forEach { (k, overrideSheet) ->
            byKey[k] = overrideSheet
        }
        return byKey.values.sortedByDescending { it.updatedAt?.seconds ?: 0L }
    }

    fun encodeSheets(sheets: List<MonthlyAttendance>): String {
        val arr = JSONArray()
        sheets.forEach { s ->
            val obj = JSONObject().apply {
                put("id", s.id)
                put("hireId", s.hireId)
                put("labourId", s.labourId)
                put("labourOwnerUid", s.labourOwnerUid)
                put("labourName", s.labourName)
                put("contractorId", s.contractorId)
                put("contractorName", s.contractorName)
                put("siteName", s.siteName)
                put("yearMonth", s.yearMonth)
                put("dailyWage", s.dailyWage)
                put("overtimeRate", s.overtimeRate)
                put("dayStatuses", JSONObject(s.dayStatuses))
                put("dayOvertime", JSONObject().apply {
                    s.dayOvertime.forEach { (k, v) -> put(k, v) }
                })
                put("dayCheckIns", JSONObject(s.dayCheckIns))
                put("dayCheckOuts", JSONObject(s.dayCheckOuts))
                put("daySites", JSONObject(s.daySites))
                put("participantUids", JSONArray(s.participantUids))
                put("updatedAtSec", s.updatedAt?.seconds ?: 0L)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    fun decodeSheets(rawJson: String?): List<MonthlyAttendance> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            val result = mutableListOf<MonthlyAttendance>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val statuses = linkedMapOf<String, String>()
                obj.optJSONObject("dayStatuses")?.let { m ->
                    val keys = m.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = m.optString(k, "").trim()
                        if (k.isNotBlank() && v.isNotBlank()) statuses[k] = v
                    }
                }
                val overtime = linkedMapOf<String, Double>()
                obj.optJSONObject("dayOvertime")?.let { m ->
                    val keys = m.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = m.optDouble(k, 0.0)
                        if (k.isNotBlank() && !v.isNaN() && v >= 0.0) overtime[k] = v
                    }
                }
                val checkIns = linkedMapOf<String, String>()
                obj.optJSONObject("dayCheckIns")?.let { m ->
                    val keys = m.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        checkIns[k] = m.optString(k, "")
                    }
                }
                val checkOuts = linkedMapOf<String, String>()
                obj.optJSONObject("dayCheckOuts")?.let { m ->
                    val keys = m.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        checkOuts[k] = m.optString(k, "")
                    }
                }
                val sites = linkedMapOf<String, String>()
                obj.optJSONObject("daySites")?.let { m ->
                    val keys = m.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        sites[k] = m.optString(k, "")
                    }
                }
                val participants = mutableListOf<String>()
                obj.optJSONArray("participantUids")?.let { pArr ->
                    for (j in 0 until pArr.length()) {
                        pArr.optString(j, "").takeIf { it.isNotBlank() }?.let { participants.add(it) }
                    }
                }
                val updatedSec = obj.optLong("updatedAtSec", 0L)
                val sheet = MonthlyAttendance(
                    id = obj.optString("id", ""),
                    hireId = obj.optString("hireId", ""),
                    labourId = obj.optString("labourId", ""),
                    labourOwnerUid = obj.optString("labourOwnerUid", ""),
                    labourName = obj.optString("labourName", ""),
                    contractorId = obj.optString("contractorId", ""),
                    contractorName = obj.optString("contractorName", ""),
                    siteName = obj.optString("siteName", ""),
                    yearMonth = obj.optString("yearMonth", ""),
                    dailyWage = obj.optInt("dailyWage", 500),
                    overtimeRate = obj.optInt("overtimeRate", 100),
                    dayStatuses = statuses,
                    dayOvertime = overtime,
                    dayCheckIns = checkIns,
                    dayCheckOuts = checkOuts,
                    daySites = sites,
                    participantUids = participants,
                    updatedAt = if (updatedSec > 0L) AppTimestamp(updatedSec, 0) else null
                )
                if (sheet.yearMonth.isNotBlank() && sheet.labourId.isNotBlank()) {
                    result.add(sheet)
                }
            }
            deduplicateSheets(result)
        }.getOrDefault(emptyList())
    }
}

class AttendanceLocalCache(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadSheets(uid: String): List<MonthlyAttendance> {
        if (uid.isBlank()) return emptyList()
        return AttendanceSheetEngine.decodeSheets(prefs.getString(keyFor(uid), null))
    }

    fun saveSheets(uid: String, sheets: List<MonthlyAttendance>) {
        if (uid.isBlank()) return
        val deduped = AttendanceSheetEngine.deduplicateSheets(sheets)
        prefs.edit().putString(keyFor(uid), AttendanceSheetEngine.encodeSheets(deduped)).apply()
    }

    fun upsertSheet(uid: String, sheet: MonthlyAttendance) {
        if (uid.isBlank()) return
        val current = loadSheets(uid).toMutableList()
        val key = AttendanceSheetEngine.sheetKey(sheet.contractorId, sheet.labourId, sheet.yearMonth)
        current.removeAll { AttendanceSheetEngine.sheetKey(it.contractorId, it.labourId, it.yearMonth) == key }
        current.add(0, sheet)
        saveSheets(uid, current)
    }

    fun clearForUser(uid: String) {
        if (uid.isBlank()) return
        prefs.edit().remove(keyFor(uid)).apply()
    }

    private fun keyFor(uid: String) = "attendance_sheets_$uid"

    companion object {
        private const val PREFS_NAME = "lac_attendance_cache"
    }
}
