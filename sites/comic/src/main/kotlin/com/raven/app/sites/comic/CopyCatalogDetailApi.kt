package com.raven.app.sites.comic

import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeObject

/** Cached CopyManga comic detail, chapter list and comment operations. */
internal class CopyCatalogDetailApi(
    private val descriptor: SiteDescriptor,
    clockMs: () -> Long,
    private val apiCopyOrHot: suspend (String, List<Pair<String, String>>) -> JsonObject,
) {
    private val detailCache = LruCache<String, JsonObject>(
        maxEntries = 64,
        ttlMs = DETAIL_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    private val chapterListCache = LruCache<String, List<CopyHotApiSupport.ChapterEntry>>(
        maxEntries = 64,
        ttlMs = DETAIL_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    suspend fun fetchComments(comicUuid: String): List<CommentItem> =
        runCatching {
            val results = apiCopyOrHot(
                "comments",
                listOf(
                    "comic_id" to comicUuid,
                    "limit" to "20",
                    "offset" to "0",
                    "platform" to "3",
                ),
            )
            CopyHotApiSupport.parseComments(results)
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())

    suspend fun fetchComicDetailResults(pathWord: String): JsonObject =
        detailCache.getOrPutSuspend(pathWord) {
            apiCopyOrHot("comic2/$pathWord", listOf("platform" to "3"))
        }

    suspend fun loadChapters(
        pathWord: String,
        groups: JsonObject?,
        forceRefresh: Boolean = false,
    ): List<CopyHotApiSupport.ChapterEntry> {
        if (!forceRefresh) {
            chapterListCache.get(pathWord)?.let { return it }
        }
        val chapters = loadCopyHotChapters(descriptor, groups) { groupPath, offset, limit ->
            apiCopyOrHot(
                "comic/$pathWord/group/$groupPath/chapters",
                listOf(
                    "limit" to limit.toString(),
                    "offset" to offset.toString(),
                    "platform" to "3",
                ),
            )
        }
        if (chapters.isNotEmpty()) {
            chapterListCache.put(pathWord, chapters)
        }
        return chapters
    }

    suspend fun loadChapterFeed(pathWord: String, forceRefresh: Boolean = false): FeedPage {
        val results = fetchComicDetailResults(pathWord)
        val chapters = loadChapters(pathWord, results.safeObject("groups"), forceRefresh = forceRefresh)
        val items = chapters.map { chapter ->
            MediaItem(
                siteId = SiteId.MANGACOPY,
                id = "$pathWord:${chapter.uuid}",
                url = "${descriptor.baseUrl}/comic/$pathWord/chapter/${chapter.uuid}",
                kind = MediaKind.SERIAL_COMIC,
                title = chapter.displayTitle,
                dateLabel = chapter.datetimeCreated,
                extra = mapOf("comicId" to pathWord, "chapterUuid" to chapter.uuid),
            )
        }
        return FeedPage(items = items, title = "全部章节")
    }

    private companion object {
        private const val DETAIL_CACHE_TTL_MS = 5 * 60 * 1_000L
    }
}
