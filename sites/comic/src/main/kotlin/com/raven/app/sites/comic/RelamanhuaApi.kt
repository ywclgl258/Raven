package com.raven.app.sites.comic

import com.raven.app.core.model.SiteId
import kotlinx.serialization.json.JsonObject

internal fun RelamanhuaSitePlugin.accessCacheKey(pathWord: String) =
    "${sessionStore?.authEpoch(SiteId.RELAMANHUA)}:$pathWord"

internal suspend fun RelamanhuaSitePlugin.fetchComicDetailResults(pathWord: String): JsonObject =
    detailCache.getOrPutSuspend(accessCacheKey(pathWord)) {
        api("comic2/$pathWord", listOf("platform" to "3"))
    }

internal suspend fun RelamanhuaSitePlugin.loadChapters(
    pathWord: String,
    groups: JsonObject?,
    forceRefresh: Boolean = false,
): List<CopyHotApiSupport.ChapterEntry> {
    val key = accessCacheKey(pathWord)
    if (!forceRefresh) {
        chapterListCache.get(key)?.let { return it }
    }
    val chapters = loadCopyHotChapters(descriptor, groups) { groupPath, offset, limit ->
        api(
            "comic/$pathWord/group/$groupPath/chapters",
            listOf(
                "limit" to limit.toString(),
                "offset" to offset.toString(),
            ),
        )
    }
    if (chapters.isNotEmpty()) {
        chapterListCache.put(key, chapters)
    }
    return chapters
}
