package com.raven.app.core.designsystem.theme

/** Default character budget for middle-truncated subtitles (paths, URLs, device endpoints). */
const val RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS: Int = 44

/** v4.0 truncation policy for files, paths, URLs, emails and hashes: keep both head and tail. */
fun middleEllipsis(text: String, maxChars: Int = 32): String {
    if (text.length <= maxChars || maxChars <= 1) return text
    val budget = maxChars - 1
    val head = (budget + 1) / 2
    val tail = budget - head
    if (head <= 0 || tail <= 0) return text.take(maxChars - 1) + "…"
    return text.take(head) + "…" + text.takeLast(tail)
}

/** Formats relative days: <= 7 days remains relative text, beyond 7 days switches to absolute date. */
fun formatRelativeOrAbsoluteDays(daysAgo: Long, absoluteDate: String, today: String = "今天", yesterday: String = "昨天"): String = when {
    daysAgo <= 0L -> today
    daysAgo == 1L -> yesterday
    daysAgo <= 7L -> "${daysAgo}天前"
    else -> absoluteDate
}
