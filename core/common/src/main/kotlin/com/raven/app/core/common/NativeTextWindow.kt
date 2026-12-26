package com.raven.app.core.common

// Even three UTF-8 bytes per UTF-16 unit plus both margins fit a 2 MiB packet.
private const val WINDOW = 512 * 1024

/** Overlap preserves matches crossing packets. Claim a match only in the window containing its start. */
internal inline fun String.forEachNativeTextWindow(
    margin: Int,
    consume: (value: String, offset: Int, from: Int, until: Int) -> Unit,
) {
    var start = 0
    while (start < length) {
        val end = start + minOf(WINDOW, length - start)
        val left = (start - margin).coerceAtLeast(0)
        val right = end + minOf(margin, length - end)
        val offset = if (left > 0 && this[left].isLowSurrogate()) left - 1 else left
        val limit = if (right < length && this[right].isLowSurrogate()) right + 1 else right
        consume(substring(offset, limit), offset, start - offset, end - offset)
        start = end
    }
}
