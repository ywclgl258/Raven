package com.raven.app.core.media.cast

import com.raven.app.core.common.RustParsers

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
    return checkNotNull(RustParsers.request(708, {
        text(value)
        long(totalLength)
    }) {
        when (int()) {
            0 -> LanCastRange.Full
            1 -> LanCastRange.Unsatisfiable
            2 -> {
                val start = long()
                val end = long()
                require(start >= 0 && (end == -1L || end >= start && end - start < Long.MAX_VALUE))
                LanCastRange.Partial(start, end.takeIf { it >= 0 })
            }
            else -> throw IllegalArgumentException("Invalid cast range")
        }
    }) { "Rust cast range (op 708) unavailable" }
}

internal fun kotlinLanCastRange(value: String, totalLength: Long): LanCastRange {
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

internal data class LanCastLengths(val total: Long, val available: Long)

internal fun lanCastLengths(
    known: Long,
    opened: Long,
    position: Long,
    requested: Long,
    contentRange: String?,
    contentLength: String?,
): LanCastLengths = checkNotNull(RustParsers.request(709, {
    long(known)
    long(opened)
    long(position)
    long(requested)
    flag(contentRange != null)
    text(contentRange ?: contentLength.orEmpty())
}) {
    val total = long()
    val available = long()
    require(total >= -1 && available >= -1)
    require(requested < 0 || available in 0..requested)
    require(opened < 0 || available in 0..opened)
    require(total < 0 || position >= 0 && available in 0..(total - position).coerceAtLeast(0))
    LanCastLengths(total, available)
}) { "Rust cast lengths (op 709) unavailable" }

internal fun lanCastRangeTotal(contentRange: String?): Long? =
    contentRange?.substringAfterLast('/')?.trim()?.toLongOrNull()?.takeIf { it >= 0 }

/** Decide again after opening the source. Its actual length and MIME can differ from the request. */
internal fun lanCastSegment(start: Long, total: Long, length: Long, contentType: String?): LanCastRange =
    checkNotNull(RustParsers.request(710, {
        long(start)
        long(total)
        long(length)
        text(contentType.orEmpty())
    }) {
        when (int()) {
            200 -> LanCastRange.Full
            416 -> LanCastRange.Unsatisfiable
            206 -> {
                val end = long()
                require(start >= 0 && length > 0 && end >= start && end - start == length - 1)
                LanCastRange.Partial(start, end)
            }
            else -> throw IllegalArgumentException("Invalid relay response")
        }
    }) { "Rust cast segment (op 710) unavailable" }
