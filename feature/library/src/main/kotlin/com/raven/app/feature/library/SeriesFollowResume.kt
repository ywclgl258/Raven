package com.raven.app.feature.library

import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.model.workId

/**
 * The unfinished chapter of this follow, from history already collapsed to one latest record per
 * (siteId, workId). Matching uses real identity only: same site, same serial work id, gallery kind
 * and a resumable (started, unfinished) reading record; titles are never compared.
 */
internal fun unfinishedChapterFor(follow: SeriesFollow, latestByWork: ReadingProgress?): ReadingProgress? {
    val progress = latestByWork ?: return null
    if (progress.siteId != follow.siteId) return null
    if (!progress.kind.isGallery) return null
    if (progress.workId != follow.seriesId) return null
    if (progress.mediaId.isBlank() || progress.url.isBlank()) return null
    return progress.takeIf(CompletionPolicy::isReadingResumable)
}

/** Opens the next unread chapter and marks that inbox entry read, keeping the old tap contract. */
internal fun LibraryNavigator.openSeriesNextUnread(
    item: UpdateInboxItem,
    markRead: (String) -> Unit,
) {
    markRead(item.id)
    openInboxItem(item)
}
