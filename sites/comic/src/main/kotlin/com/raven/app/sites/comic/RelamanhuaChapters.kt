package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.copyHostOrder
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import com.raven.app.core.sitespi.safeBool
import com.raven.app.core.sitespi.safeObject

internal class RelaRestrictedChapter : SiteException.Forbidden(
    message = "本章受限，请在原站确认阅读权限",
    siteId = SiteId.RELAMANHUA,
)

internal const val RELA_ACCESS_UNKNOWN = "阅读权限未知"

internal suspend fun RelamanhuaSitePlugin.loadChapterFeed(pathWord: String, forceRefresh: Boolean = false): FeedPage {
    val results = fetchComicDetailResults(pathWord)
    val chapters = loadChapters(pathWord, results.safeObject("groups"), forceRefresh = forceRefresh)
    val items = chapters.map { chapter ->
        MediaItem(
            siteId = SiteId.RELAMANHUA,
            id = "$pathWord:${chapter.uuid}",
            url = "${descriptor.baseUrl}/v2h5/comicContent/$pathWord/${chapter.uuid}",
            kind = MediaKind.SERIAL_COMIC,
            title = chapter.displayTitle,
            dateLabel = chapter.datetimeCreated,
            extra = buildMap {
                put("comicId", pathWord)
                put("chapterUuid", chapter.uuid)
                if (chapter.locked) markRestrictedChapter() else put("accessLabel", RELA_ACCESS_UNKNOWN)
            },
        )
    }
    return FeedPage(items = items, title = "全部章节")
}

internal suspend fun RelamanhuaSitePlugin.loadChapterImages(
    pathWord: String,
    uuid: String,
    forceReload: Boolean,
): List<String> {
    if (uuid.isBlank()) return emptyList()
    val cacheKey = "${accessCacheKey(pathWord)}:$uuid"
    if (!forceReload) {
        chapterImageCache.get(cacheKey)?.let { return it }
    }
    val results = api("comic/$pathWord/chapter/$uuid", listOf("platform" to "3"))
    val chapterObj = results.safeObject("chapter") ?: results
    if (results.safeBool("is_lock") || chapterObj.safeBool("is_lock")) throw RelaRestrictedChapter()
    val images = CopyHotApiSupport.orderChapterImages(chapterObj)
    if (images.isNotEmpty()) {
        chapterImageCache.put(cacheKey, images)
    }
    return images
}

internal suspend fun RelamanhuaSitePlugin.api(
    path: String,
    query: List<Pair<String, String>> = emptyList(),
): JsonObject = apiDecoded(path, query, CopyResponse::results)

internal suspend fun <T> RelamanhuaSitePlugin.apiDecoded(
    path: String,
    query: List<Pair<String, String>>,
    decode: (CopyResponse) -> T,
): T {
    val epoch = sessionStore?.authEpoch(SiteId.RELAMANHUA)
    val token = sessionStore?.getBearerToken(SiteId.RELAMANHUA)?.takeIf { it.isNotBlank() }
    val authEpoch = if (token != null) epoch else null
    val candidates = if (token == null) apiRouter.candidateHosts() else CopyHotApiSupport.HOTMANGA_API_HOSTS
    val routeKey = httpClient.currentRouteKey(
        candidates.map { "https://$it/api/v3/comics" },
    )
    val ordered = apiRouter.copyHostOrder(routeKey, candidates, RelamanhuaSitePlugin.MAX_HOST_ATTEMPTS)

    val headers = CopyHotApiSupport.buildHotmangaHeaders(token)
    var lastError: Throwable? = null

    for (host in ordered) {
        try {
            val result = apiTransport.request(host, path, query, headers, authEpoch, decode)
            apiRouter.reportHostSuccess(host, routeKey)
            return result
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            if (error is SiteException.Cancelled) throw error
            apiRouter.reportHostFailure(host, routeKey, error)
            if (CopyAppProtocol.repeatedInvalidResponse(lastError, error)) throw error
            lastError = error
        }
    }
    throw lastError ?: SiteException.Network("热辣漫画接口节点均不可用", siteId = SiteId.RELAMANHUA)
}
