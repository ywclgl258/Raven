package com.raven.app.feature.reader.novel

import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry

internal fun resolveVolumeIndexForChapter(
    volumes: List<NovelVolume>,
    chapterId: String?,
): Int {
    if (volumes.isEmpty()) return -1
    val chId = chapterId?.takeIf { it.isNotBlank() } ?: return 0
    val volPrefix = chId.substringBefore("-e")
    val matched = volumes.indexOfFirst { vol ->
        vol.chapters.any { it.id == chId } || (vol.id.isNotBlank() && vol.id == volPrefix)
    }
    return if (matched >= 0) matched else 0
}

internal fun List<NovelVolume>.withLoadedVolumeChapters(
    volumeIndex: Int,
    chapters: List<NovelChapterRef>,
): List<NovelVolume> = mapIndexed { idx, vol ->
    if (idx == volumeIndex) vol.copy(chapters = chapters, lazyChapters = false) else vol
}

internal suspend fun fetchLazyVolumeChapters(
    siteRegistry: SiteRegistry,
    siteId: SiteId,
    volume: NovelVolume,
): List<NovelChapterRef> {
    val source = siteRegistry.require(siteId).novelSource ?: error("站点 ${siteId.value} 不支持轻小说读取")
    return source.loadVolumeChapters(volume.detailUrl)
}

internal fun NovelDetail.findResumeChapter(chapterId: String?, url: String?): NovelChapterRef? {
    val cleanId = chapterId?.takeIf { it.isNotBlank() }
    val cleanUrl = url?.takeIf { it.isNotBlank() }
    if (cleanId == null && cleanUrl == null) return null
    return volumes.asSequence().flatMap { it.chapters.asSequence() }.firstOrNull { chapter ->
        if (cleanId != null) chapter.id == cleanId else chapter.url == cleanUrl
    }
}
