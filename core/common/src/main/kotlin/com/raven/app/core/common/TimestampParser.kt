package com.raven.app.core.common

internal fun nativeTimeValue(operation: Int, input: String, nowEpochDay: Long? = null): Long? =
    RustParsers.request(operation, {
        nowEpochDay?.let { long(it) }
        text(input)
    }) { if (flag()) long() else Long.MIN_VALUE }?.takeUnless { it == Long.MIN_VALUE }

data class TimestampSpan(
    val start: Int,
    val end: Int,
    val positionMs: Long,
    val matchedText: String,
)

/**
 * Parses clickable `HH:MM:SS` / `MM:SS` timestamps from descriptions/comments and formats durations.
 */
object TimestampParser {
    /**
     * Finds all timestamp spans in [text]. If [maxDurationMs] is supplied, timestamps exceeding
     * [maxDurationMs] (or when [maxDurationMs] <= 0) are excluded.
     */
    fun parseSpans(text: String, maxDurationMs: Long? = null): List<TimestampSpan> {
        if (text.isBlank()) return emptyList()
        if (maxDurationMs != null && maxDurationMs <= 0L) return emptyList()
        return buildList {
            text.forEachNativeTextWindow(16) { value, offset, from, limit ->
                checkNotNull(RustParsers.request(843, { bytes(value.toByteArray()) }) {
                    repeat(count(16)) {
                        val start = int()
                        val end = int()
                        val position = long()
                        require(start >= 0 && end in start..value.length)
                        if (start in from until limit && (maxDurationMs == null || position <= maxDurationMs)) {
                            add(TimestampSpan(offset + start, offset + end, position, value.substring(start, end)))
                        }
                    }
                }) { "Timestamp spans unavailable" }
            }
        }
    }

    /**
     * Parses `HH:MM:SS`, `MM:SS`, ISO-8601 (`PT1H31M0S`), or CJK duration (`1小時20分30秒`) into milliseconds.
     */
    fun parseDurationToMs(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return nativeTimeValue(842, trimmed)
    }

    /**
     * Formats a non-negative whole-second duration as `MM:SS` (`< 1h`) or `H:MM:SS` (`>= 1h`).
     * Negative values clamp to `00:00`. Digits are ASCII and locale-independent.
     */
    fun formatDurationSeconds(totalSeconds: Int): String {
        val clamped = totalSeconds.coerceAtLeast(0)
        val hours = clamped / 3600
        val minutes = (clamped % 3600) / 60
        val seconds = clamped % 60
        return if (hours > 0) {
            "$hours:${padTwo(minutes)}:${padTwo(seconds)}"
        } else {
            "${padTwo(minutes)}:${padTwo(seconds)}"
        }
    }

    fun formatPositionMs(positionMs: Long): String =
        formatDurationSeconds((positionMs.coerceAtLeast(0L) / 1000L).toInt())

    private fun padTwo(value: Int): String = if (value < 10) "0$value" else value.toString()
}

/**
 * Parses human-entered 1-based page selections such as `"1, 3, 5-8"` or `"1，3 5–8"`.
 */
object PageSelectionParser {
    fun parse(raw: String, totalPages: Int): List<Int> {
        require(totalPages > 0) { "Total page count must be positive" }
        val pages = linkedSetOf<Int>()
        val parts = raw.split(',', '，', ' ')
            .map(String::trim)
            .filter(String::isNotEmpty)
        require(parts.isNotEmpty()) { "Page selection must not be empty" }

        for (part in parts) {
            val bounds = part.split('-', '–', '—', limit = 2)
            val start = bounds[0].trim().toIntOrNull()
                ?: throw IllegalArgumentException("Invalid page token: $part")
            val end = if (bounds.size == 2) {
                bounds[1].trim().toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid page range: $part")
            } else {
                start
            }
            require(start in 1..totalPages && end in 1..totalPages && start <= end) {
                "Page range $start-$end out of bounds 1..$totalPages"
            }
            for (p in start..end) pages.add(p)
        }
        return pages.sorted()
    }
}
