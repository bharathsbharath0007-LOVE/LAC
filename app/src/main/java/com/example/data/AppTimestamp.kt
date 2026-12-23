package com.example.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin UTC timestamp model compatible with Supabase PostgreSQL TIMESTAMPTZ (ISO-8601).
 */
data class AppTimestamp(
    val seconds: Long,
    val nanoseconds: Int = 0
) : Comparable<AppTimestamp> {

    constructor(date: Date) : this(
        seconds = date.time / 1000L,
        nanoseconds = ((date.time % 1000L).toInt().coerceAtLeast(0)) * 1_000_000
    )

    fun toDate(): Date = Date(seconds * 1000L + (nanoseconds / 1_000_000L))

    fun toIsoString(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(toDate())
    }

    override fun compareTo(other: AppTimestamp): Int {
        val cmp = seconds.compareTo(other.seconds)
        return if (cmp != 0) cmp else nanoseconds.compareTo(other.nanoseconds)
    }

    companion object {
        fun now(): AppTimestamp = AppTimestamp(Date())

        fun fromEpochMillis(ms: Long): AppTimestamp = AppTimestamp(Date(ms))

        /**
         * Parses PostgreSQL / PostgREST ISO-8601 TIMESTAMPTZ strings such as:
         * - 2026-12-15T10:20:30.123456+00:00
         * - 2026-12-15T10:20:30Z
         * - 2026-12-15T10:20:30.123Z
         */
        fun parseIso(raw: String?): AppTimestamp? {
            val s = raw?.trim().orEmpty()
            if (s.isEmpty() || s.equals("null", ignoreCase = true)) return null
            // Normalize fractional seconds to 3 digits and "+00:00" / "+00" to "Z" for API 24+ SimpleDateFormat
            val normalized = normalizeIsoForSimpleDateFormat(s)
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mm:ss.SSSX",
                "yyyy-MM-dd'T'HH:mm:ssX",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd"
            )
            for (pattern in patterns) {
                runCatching {
                    val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                        isLenient = false
                    }
                    val date = fmt.parse(normalized)
                    if (date != null) return AppTimestamp(date)
                }
            }
            return null
        }

        private fun normalizeIsoForSimpleDateFormat(input: String): String {
            var out = input.replace(' ', 'T')
            if (out.endsWith("+00:00")) out = out.dropLast(6) + "Z"
            else if (out.endsWith("+00")) out = out.dropLast(3) + "Z"
            val dotIdx = out.indexOf('.')
            if (dotIdx > 0) {
                var endFrac = dotIdx + 1
                while (endFrac < out.length && out[endFrac].isDigit()) endFrac++
                val frac = out.substring(dotIdx + 1, endFrac)
                val millis = when {
                    frac.length >= 3 -> frac.substring(0, 3)
                    else -> frac.padEnd(3, '0')
                }
                out = out.substring(0, dotIdx + 1) + millis + out.substring(endFrac)
            }
            return out
        }
    }
}

typealias Timestamp = AppTimestamp
