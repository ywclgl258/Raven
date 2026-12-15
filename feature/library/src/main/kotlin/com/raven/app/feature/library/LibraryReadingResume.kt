package com.raven.app.feature.library

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingResumeRecord
import com.raven.app.core.model.ReadingResumeTarget
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.resolveReadingResume

/** Routes one library reading record through the shared media-kind dispatch. */
internal fun LibraryNavigator.openReadingResume(record: ReadingResumeRecord) {
    when (val target = resolveReadingResume(record)) {
        is ReadingResumeTarget.NovelChapter -> openNovelReader(
            siteId = SiteId.of(target.route.siteId),
            mediaId = target.route.mediaId,
            novelUrl = target.route.novelUrl,
            chapterId = target.route.chapterId,
            chapterUrl = target.route.chapterUrl,
            novelTitle = target.route.novelTitle,
            coverUrl = target.route.coverUrl,
        )
        is ReadingResumeTarget.NovelDirectory -> openNovel(
            siteId = SiteId.of(target.route.siteId),
            mediaId = target.route.mediaId,
            url = target.route.url,
            title = target.route.title,
            coverUrl = target.route.coverUrl,
            notice = target.notice,
        )
        is ReadingResumeTarget.GalleryPages -> openReader(
            siteId = target.siteId,
            mediaId = target.mediaId,
            url = target.url,
            startPage = target.startPage,
            offlineOnly = target.siteId.isLocal,
        )
        // The page cannot name its chapter: open the work directory, where the chapter picker and
        // its "旧阅读记录无法确定章节" notice take over instead of replaying the page elsewhere.
        is ReadingResumeTarget.GalleryDirectory -> openGallery(
            siteId = target.siteId,
            mediaId = target.mediaId,
            url = target.url,
        )
    }
}

internal fun LibraryNavigator.openProfileContinue(entry: ProfileContinueItem) =
    openReadingResume(entry.toResumeRecord())

internal fun HistoryEntryUi.toResumeRecord(): ReadingResumeRecord = resumeRecord(
    siteId = siteId, kind = kind, mediaId = mediaId, url = url, title = title, coverUrl = coverUrl,
    currentPage = resumePage, seriesId = seriesId, seriesUrl = seriesUrl,
)

internal fun ProfileContinueItem.toResumeRecord(): ReadingResumeRecord = resumeRecord(
    siteId = siteId, kind = kind, mediaId = mediaId, url = url, title = title, coverUrl = coverUrl,
    currentPage = resumePage, seriesId = seriesId, seriesUrl = seriesUrl,
)

internal fun ProfileHeroItem.toResumeRecord(): ReadingResumeRecord = resumeRecord(
    siteId = siteId, kind = kind, mediaId = mediaId, url = url, title = title, coverUrl = coverUrl,
    currentPage = resumePage, seriesId = seriesId, seriesUrl = seriesUrl,
)

private fun resumeRecord(
    siteId: SiteId,
    kind: MediaKind,
    mediaId: String,
    url: String,
    title: String,
    coverUrl: String,
    currentPage: Int,
    seriesId: String?,
    seriesUrl: String?,
): ReadingResumeRecord = ReadingResumeRecord(
    siteId = siteId,
    kind = kind,
    mediaId = mediaId,
    url = url,
    title = title,
    coverUrl = coverUrl,
    currentPage = currentPage,
    seriesId = seriesId,
    seriesTitle = title,
    seriesUrl = seriesUrl,
)
