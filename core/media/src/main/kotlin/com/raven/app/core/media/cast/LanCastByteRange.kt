package com.raven.app.core.media.cast

/** Parsed `Range` request for the LAN cast relay. */
internal sealed interface LanCastRange {
    /** No (valid) range request: serve the whole resource. */
    data object Full : LanCastRange

    /** A valid range that does not intersect the resource. */
    data object Unsatisfiable : LanCastRange

    /**
     * Single byte range. [endInclusive] is `null` for an open-ended request (`bytes=<start>-`)
     * whose total length is not known yet.
     */
    data class Partial(val start: Long, val endInclusive: Long?) : LanCastRange
}

/**
 * Parses a single `Range: bytes=...` header.
 *
 * Multiple/unsupported/malformed ranges are intentionally ignored (full response), matching
 * RFC 7233 §3.1. Suffix ranges require a known total length; otherwise they degrade to full.
 */
internal fun parseLanCastRange(header: String?, totalLength: Long): LanCastRange {
    val value = header?.trim().orEmpty()
    if (value.isEmpty()) return LanCastRange.Full
    if (!value.startsWith("bytes=", ignoreCase = true)) return LanCastRange.Full
    val spec = value.substringAfter('=').trim()
    if (spec.isEmpty() || spec.contains(',')) return LanCastRange.Full
    val dash = spec.indexOf('-')
    if (dash < 0) return LanCastRange.Full
    val startPart = spec.substring(0, dash).trim()
    val endPart = spec.substring(dash + 1).trim()

    if (startPart.isEmpty()) {
        // Suffix range: last N bytes.
        val suffix = endPart.toLongOrNull()?.takeIf { it > 0L } ?: return LanCastRange.Full
        if (totalLength < 0L) return LanCastRange.Full
        if (totalLength == 0L) return LanCastRange.Unsatisfiable
        if (suffix >= totalLength) return LanCastRange.Partial(0L, totalLength - 1L)
        return LanCastRange.Partial(totalLength - suffix, totalLength - 1L)
    }

    val start = startPart.toLongOrNull()?.takeIf { it >= 0L } ?: return LanCastRange.Full
    val requestedEnd = if (endPart.isEmpty()) null else endPart.toLongOrNull() ?: return LanCastRange.Full
    if (requestedEnd != null && requestedEnd < start) return LanCastRange.Full
    if (totalLength >= 0L) {
        if (start >= totalLength) return LanCastRange.Unsatisfiable
        val end = minOf(requestedEnd ?: (totalLength - 1L), totalLength - 1L)
        return LanCastRange.Partial(start, end)
    }
    return LanCastRange.Partial(start, requestedEnd?.takeUnless { it - start == Long.MAX_VALUE })
}
