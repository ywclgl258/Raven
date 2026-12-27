package com.raven.app.feature.reader.novel

import com.raven.app.core.common.OfflineNaming
import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.media.download.OfflineMediaHandle
import com.raven.app.core.media.download.file.FileDownloadSpec
import com.raven.app.core.media.download.file.FileUnit
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import java.io.File

/** A transient reading cache cannot satisfy a library download. The engine reuses existing files. */
internal fun chaptersForDownload(
    chapters: List<NovelChapterRef>,
    offline: OfflineMediaHandle.OfflineNovel?,
): List<NovelChapterRef> {
    val manifest = offline?.manifest ?: return chapters
    if (manifest.units.size == chapters.size && chapters.indices.any { manifest.units[it].key != chapters[it].id }) {
        return chapters
    }
    val names = manifest.units.associate { it.key to it.fileName }
    val complete = chapters.all { chapter ->
        val name = OfflineNaming.chapterFileName(chapter.id)
        names[chapter.id] == name && File(offline.folder, name).let { it.isFile && it.length() > 0L }
    }
    return if (complete) emptyList() else chapters
}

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
    workAuthors: List<AuthorRef> = emptyList(),
    workDescription: String = "",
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
        authors = workAuthors,
        description = workDescription,
        units = chapters.map { chapter ->
            FileUnit(
                key = chapter.id,
                fileName = OfflineNaming.chapterFileName(chapter.id),
                url = chapter.url,
                label = chapter.title,
            )
        },
    )
    coordinator.enqueueFile(spec)
}
