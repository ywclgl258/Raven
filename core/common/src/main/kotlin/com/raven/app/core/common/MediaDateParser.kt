package com.raven.app.core.common

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/**
 * API 24-safe UTC date parser and range matcher for published media dates (`YYYY-MM-DD`,
 * slash/dot dates, Chinese dates, English month names, and EN/ZH relative labels).
 */
object MediaDateParser {
    private const val MILLIS_PER_DAY: Long = 86_400_000L
    private val utcZone: TimeZone = TimeZone.getTimeZone("UTC")

    fun currentUtcEpochDay(nowMs: Long = System.currentTimeMillis()): Long =
        floorDivDays(nowMs)

    fun parseIsoDateToEpochDay(isoDate: String?): Long? {
        val text = isoDate?.trim().orEmpty()
        if (text.isEmpty()) return null
        return nativeTimeValue(844, text)
    }

    fun formatEpochDayToIso(epochDay: Long): String {
        val cal = GregorianCalendar(utcZone).apply {
            clear()
            timeInMillis = epochDay * MILLIS_PER_DAY
        }
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        return String.format(Locale.ROOT, "%04d-%02d-%02d", y, m, d)
    }

    fun parseMediaDateLabelToEpochDay(
        dateLabel: String?,
        nowEpochDay: Long = currentUtcEpochDay(),
    ): Long? {
        val raw = dateLabel?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return nativeTimeValue(841, raw, nowEpochDay)
    }

    fun matchesDateRange(
        dateLabel: String?,
        publishedFrom: String?,
        publishedTo: String?,
        nowEpochDay: Long = currentUtcEpochDay(),
    ): Boolean {
        val rawFrom = parseIsoDateToEpochDay(publishedFrom)
        val rawTo = parseIsoDateToEpochDay(publishedTo)
        if (rawFrom == null && rawTo == null) return true
        val fromDay = if (rawFrom != null && rawTo != null) minOf(rawFrom, rawTo) else rawFrom
        val toDay = if (rawFrom != null && rawTo != null) maxOf(rawFrom, rawTo) else rawTo
        val itemDay = parseMediaDateLabelToEpochDay(dateLabel, nowEpochDay) ?: return false
        if (fromDay != null && itemDay < fromDay) return false
        if (toDay != null && itemDay > toDay) return false
        return true
    }

    private fun floorDivDays(epochMs: Long): Long =
        if (epochMs >= 0L) {
            epochMs / MILLIS_PER_DAY
        } else {
            ((epochMs + 1L) / MILLIS_PER_DAY) - 1L
        }
}
