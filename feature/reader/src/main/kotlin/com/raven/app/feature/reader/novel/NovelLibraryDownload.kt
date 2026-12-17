package com.raven.app.feature.reader.novel

import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.download.file.FileDownloadSpec
import com.raven.app.core.media.download.file.FileUnit
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

import com.raven.app.core.common.OfflineNaming

/** Enqueues novel chapters into the shared offline download system under `kind = NOVEL`. */
internal suspend fun enqueueNovelDownload(
    coordinator: DownloadCoordinator,
    siteId: SiteId,
    mediaId: String,
    title: String,
    coverUrl: String,
    workUrl: String,
    workTags: List<TagRef>,
    chapters: List<NovelChapterRef>,
) {
    if (chapters.isEmpty()) return
    val spec = FileDownloadSpec(
        siteId = siteId,
        mediaId = mediaId,
        kind = DownloadKind.NOVEL,
        title = title,
        coverUrl = coverUrl,
        url = workUrl,
        tags = workTags,
        units = chapters.map { chapter ->
            FileUnit(
                key = chapter.id,
                fileName = OfflineNaming.chapterFileName(chapter.id),
                url = chapter.url,
            )
        },
    )
    coordinator.enqueueFile(spec)
}
