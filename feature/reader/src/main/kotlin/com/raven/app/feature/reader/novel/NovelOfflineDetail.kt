package com.raven.app.feature.reader.novel

import com.raven.app.core.media.download.file.OfflineFileManifest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId

/** Rebuilds the novel detail page from the persisted file manifest and cached chapter files. */
internal fun buildOfflineNovelDetail(
    route: RavenRoute.NovelDetail,
    siteId: SiteId,
    manifest: OfflineFileManifest?,
    cachedChapterIds: List<String>,
): NovelDetail {
    val tags = manifest?.tags.orEmpty()
    val authors = manifest?.authors.orEmpty()
    val item = MediaItem(
        siteId = siteId,
        id = route.mediaId,
        url = manifest?.url?.takeIf(String::isNotBlank) ?: route.url,
        kind = MediaKind.NOVEL,
        title = manifest?.title?.takeIf(String::isNotBlank) ?: route.title.ifBlank { route.mediaId },
        coverUrl = manifest?.coverUrl?.takeIf(String::isNotBlank) ?: route.coverUrl,
        author = authors.firstOrNull(),
        tags = tags,
    )
    val units = manifest?.units.orEmpty()
    val chapters = if (units.isNotEmpty()) {
        units.map { unit ->
            NovelChapterRef(
                id = unit.key,
                title = unit.label.ifBlank { unit.fileName.ifBlank { unit.key } },
                url = unit.url,
            )
        }
    } else {
        cachedChapterIds.map { id -> NovelChapterRef(id = id, title = id, url = "") }
    }
    val volumes = if (chapters.isEmpty()) emptyList() else listOf(NovelVolume(title = "已下载章节", chapters = chapters))
    return NovelDetail(
        item = item,
        description = manifest?.description.orEmpty(),
        authors = authors,
        tags = tags,
        volumes = volumes,
    )
}
