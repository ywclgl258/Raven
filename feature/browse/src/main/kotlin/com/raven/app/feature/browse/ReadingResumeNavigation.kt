package com.raven.app.feature.browse

import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ReadingResumeTarget
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.resolveReadingResume
import com.raven.app.core.model.toResumeRecord

/** Routes one home-shelf reading record through the shared media-kind dispatch. */
internal fun BrowseNavigator.openReadingResume(progress: ReadingProgress) {
    when (val target = resolveReadingResume(progress.toResumeRecord())) {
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
        )
        is ReadingResumeTarget.GalleryDirectory -> openGallery(
            siteId = target.siteId,
            mediaId = target.mediaId,
            url = target.url,
        )
    }
}
