package com.raven.app.core.common

import kotlin.math.floor

/**
 * Formats a byte count using binary 1024-based units (`0 B`, `512 B`, `1 KB`, `1.5 MB`, `2.4 GB`).
 *
 * Single owner for every human-readable size in the app: storage summaries, download
 * notifications and local-import progress all render through this rule, so the same size can
 * no longer appear as `1.5 GB` in one surface and `1.50 GB` in another. Negative values clamp
 * cleanly to `"0 B"`.
 *
 * Rounding is deterministic half-up with no locale-dependent decimal separator: values below
 * 100 keep one decimal and drop a trailing `.0`, values at or above 100 round to a whole number
 * (rolling over to the next unit when rounding reaches 1024).
 */
fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1_024L) return "$bytes B"

    val units = arrayOf("KB", "MB", "GB", "TB", "PB")
    var value = bytes.toDouble()
    var unitIndex = -1
    while (value >= 1_024.0 && unitIndex < units.lastIndex) {
        value /= 1_024.0
        unitIndex++
    }
    return scaledByteText(value = value, unitIndex = unitIndex, units = units)
}

/** Half-up rounding for the 1024-based unit ladder, always spaced (`1.5 MB`, never `1.5MB`). */
private fun scaledByteText(value: Double, unitIndex: Int, units: Array<String>): String {
    if (value >= 100.0) {
        val rounded = floor(value + 0.5).toLong()
        return if (rounded >= 1_024L && unitIndex < units.lastIndex) {
            "1 ${units[unitIndex + 1]}"
        } else {
            "$rounded ${units[unitIndex]}"
        }
    }
    val tenths = floor(value * 10.0 + 0.5).toLong()
    val whole = tenths / 10L
    val fraction = tenths % 10L
    return when {
        whole >= 100L || fraction == 0L -> "$whole ${units[unitIndex]}"
        else -> "$whole.$fraction ${units[unitIndex]}"
    }
}
