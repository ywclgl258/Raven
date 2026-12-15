package com.raven.app.sites.comic

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.safeBool
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject

internal class RelaRestrictedChapter : SiteException.Forbidden(
    message = "本章受限，请在原站确认阅读权限",
    siteId = SiteId.RELAMANHUA,
)

internal const val RELA_ACCESS_UNKNOWN = "阅读权限未知"

internal fun MutableMap<String, String>.markRestrictedChapter() {
    put("accessLabel", "本章受限")
    put("chapterRestricted", "true")
}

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
): JsonObject {
    val epoch = sessionStore?.authEpoch(SiteId.RELAMANHUA)
    val token = sessionStore?.getBearerToken(SiteId.RELAMANHUA)?.takeIf { it.isNotBlank() }
    val authEpoch = if (token != null) epoch else null
    val candidates = if (token == null) apiRouter.candidateHosts() else CopyHotApiSupport.HOTMANGA_API_HOSTS
    val routeKey = httpClient.currentRouteKey(
        candidates.map { "https://$it/api/v3/comics" },
    )
    val preferred = apiRouter.activeHost(routeKey)
    val ordered = buildList {
        if (preferred in candidates) add(preferred)
        candidates.forEach { if (it !in this) add(it) }
    }.take(RelamanhuaSitePlugin.MAX_HOST_ATTEMPTS)

    val headers = CopyHotApiSupport.buildHotmangaHeaders(token)
    var lastError: Throwable? = null

    for (host in ordered) {
        val builder = ComicUrl.parse("https://$host/api/v3")?.addPathSegments(path)
            ?: throw SiteException.ParseError("热辣漫画接口地址无效", siteId = SiteId.RELAMANHUA)
        val url = query.fold(builder) { acc, (k, v) -> acc.addQueryParameter(k, v) }.toString()
        try {
            if (authEpoch != null && sessionStore?.authEpoch(SiteId.RELAMANHUA) != authEpoch) {
                throw SiteException.Cancelled("热辣漫画会话已切换", siteId = SiteId.RELAMANHUA)
            }
            val response = httpClient.getText(
                url = url,
                siteId = SiteId.RELAMANHUA,
                kind = SiteRequestKind.API,
                headers = headers,
                allowCache = authEpoch == null,
                authEpoch = authEpoch,
            )
            if (authEpoch != null && sessionStore?.authEpoch(SiteId.RELAMANHUA) != authEpoch) {
                throw SiteException.Cancelled("热辣漫画会话已切换", siteId = SiteId.RELAMANHUA)
            }
            response.throwIfNotSuccessful(SiteId.RELAMANHUA, descriptor.displayName)
            val root = runCatching { json.parseToJsonElement(response.bodyText()).jsonObject }.getOrNull()
                ?: throw SiteException.ParseError("热辣漫画接口数据格式异常", siteId = SiteId.RELAMANHUA)
            val code = root.safeInt("code") ?: 200
            if (code != 200) {
                CopyHotApiSupport.parseApiErrorOrNull(code, root.safeString("message"), SiteId.RELAMANHUA)
                    ?.let { throw it }
            }
            apiRouter.reportHostSuccess(host, routeKey)
            return root.safeObject("results") ?: JsonObject(emptyMap())
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (error is SiteException.Cancelled) throw error
            apiRouter.reportHostFailure(host, routeKey, error)
            lastError = error
        }
    }
    throw lastError ?: SiteException.Network("热辣漫画接口节点均不可用", siteId = SiteId.RELAMANHUA)
}
