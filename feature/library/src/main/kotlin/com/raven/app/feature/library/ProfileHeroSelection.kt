package com.raven.app.feature.library

import com.raven.app.core.model.ShelfItem
import com.raven.app.core.sitespi.SiteRegistry

internal fun SiteRegistry.resolveProfileHeroItem(
    continueItems: List<ProfileContinueItem>,
    watchLaterItems: List<ShelfItem>,
): ProfileHeroItem? {
    val topContinue = continueItems.firstOrNull()
    if (topContinue != null) {
        val actionLabel = when {
            topContinue.kind.isAudio -> "继续收听"
            topContinue.kind.isVideo -> "继续观看"
            else -> "继续阅读"
        }
        return ProfileHeroItem(
            source = ProfileHeroSource.CONTINUE_ACTIVITY,
            siteId = topContinue.siteId,
            siteLabel = topContinue.siteLabel,
            mediaId = topContinue.mediaId,
            url = topContinue.url,
            kind = topContinue.kind,
            title = topContinue.title,
            coverUrl = topContinue.coverUrl,
            progressFraction = topContinue.progressFraction.takeIf { it > 0f },
            statusBadge = actionLabel,
            resumeCaption = "${topContinue.siteLabel} · ${topContinue.resumeLabel}",
            ctaLabel = actionLabel,
            resumePage = topContinue.resumePage,
            mediaItem = topContinue.mediaItem,
            workId = topContinue.workId,
            seriesUrl = topContinue.seriesUrl,
            seriesId = topContinue.seriesId,
        )
    }

    val fallback = watchLaterItems.firstOrNull { !it.completed } ?: watchLaterItems.firstOrNull() ?: return null
    val siteLabel = displayNameFor(fallback.siteId)
    val actionLabel = when {
        fallback.kind.isAudio -> "开始收听"
        fallback.kind.isVideo -> "开始观看"
        else -> "开始阅读"
    }
    return ProfileHeroItem(
        source = ProfileHeroSource.WATCH_LATER_FALLBACK,
        siteId = fallback.siteId,
        siteLabel = siteLabel,
        mediaId = fallback.mediaId,
        url = fallback.url,
        kind = fallback.kind,
        title = fallback.title,
        coverUrl = fallback.coverUrl,
        progressFraction = null,
        statusBadge = "稍后看推荐",
        resumeCaption = "$siteLabel · ${fallback.kind.displayLabel()}",
        ctaLabel = actionLabel,
        resumePage = 1,
        mediaItem = fallback.toMediaItem(),
    )
}
