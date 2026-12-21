package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers

/** Only the platform renderer may see a task's title, path or failure text. */
internal data class DownloadNotice(
    val redacted: Boolean,
    val allowPause: Boolean,
    val visibleCount: Int,
    val progress: Int,
    val max: Int,
    val eventId: Int,
) {
    val indeterminate: Boolean get() = max == 0

    companion object {
        fun resolve(
            sensitive: Boolean,
            disguised: Boolean,
            activeCount: Int = 0,
            blocked: Boolean = false,
            indeterminate: Boolean = false,
            progress: Int = 0,
            max: Int = 0,
            idHash: Int = 0,
        ): DownloadNotice {
            RustParsers.request(725, {
                flag(sensitive)
                flag(disguised)
                flag(blocked)
                flag(indeterminate)
                int(activeCount)
                int(progress)
                int(max)
                int(idHash)
            }) {
                val notice = DownloadNotice(int() == 1, int() == 1, int(), int(), int(), int())
                require(!(sensitive || disguised) || notice.redacted)
                require(!notice.redacted || (notice.visibleCount == 0 && notice.max == 0 && notice.progress == 0))
                require(notice.progress in 0..notice.max && notice.eventId in 10_000..109_999)
                notice
            }?.let { return it }
            val hidden = DownloadNotifications.isEffectiveNotificationPrivacySensitive(sensitive, disguised)
            val limit = if (hidden || blocked || indeterminate || max <= 0) 0 else max
            return DownloadNotice(
                hidden,
                DownloadNotifications.shouldAttachPauseAction(activeCount, blocked),
                if (!hidden && activeCount > 1) activeCount else 0,
                progress.coerceIn(0, limit),
                limit,
                10_000 + ((idHash and Int.MAX_VALUE) % 100_000),
            )
        }
    }
}
