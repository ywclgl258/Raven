package com.raven.app.sites.comic

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.isChallengeResponse
import com.raven.app.core.sitespi.throwIfNotSuccessful as throwIfNotSuccessfulShared
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement

internal suspend fun NhentaiSitePlugin.fetchCdn(forceRefresh: Boolean): NhentaiSitePlugin.NhentaiCdn {
    return cdnCache.getOrPutSuspend(NhentaiSitePlugin.CDN_CACHE_KEY, forceRefresh) {
        val element = fetchJson("${descriptor.baseUrl}/api/v2/cdn", forceRefresh = forceRefresh)
        parseCdn(element.asObjectOrThrow("nhentai CDN 响应格式无效"))
    }
}

internal suspend fun NhentaiSitePlugin.fetchGalleryInfo(id: String, forceRefresh: Boolean): NhentaiGallery =
    cachedResponse("${descriptor.baseUrl}/api/v2/galleries/$id", forceRefresh) { decodeGallery(it) }

internal suspend fun NhentaiSitePlugin.fetchListing(url: String): NhentaiListing =
    cachedResponse(url, false) { decodeListing(it) }

internal suspend fun NhentaiSitePlugin.fetchRelatedOrNull(id: String): NhentaiListing? =
    runCatching { fetchListing("${descriptor.baseUrl}/api/v2/galleries/$id/related") }
        .onFailure { if (it is CancellationException) throw it }
        .getOrNull()

internal fun NhentaiSitePlugin.parseRelatedGalleries(
    id: String,
    listing: NhentaiListing?,
    cdn: NhentaiSitePlugin.NhentaiCdn,
): List<MediaItem> = listing?.cards.orEmpty().mapNotNull { card ->
    parseCardOrNull(card, cdn)
}.filter { it.id != id }.distinctBy { it.id }

internal suspend fun NhentaiSitePlugin.fetchJson(url: String, forceRefresh: Boolean = false): JsonElement =
    cachedResponse(url, forceRefresh) { NhentaiRaw(parseApiJson(it)) }.element

internal suspend fun NhentaiSitePlugin.fetchCommentPage(gallery: Long, page: Int): NhentaiDiscussion =
    cachedResponse("${descriptor.baseUrl}/api/v2/galleries/$gallery/comments?page=$page", true) {
        NhentaiDiscussion(decodeCommentPage(it, gallery, page))
    }

private suspend inline fun <reified T : NhentaiResponse> NhentaiSitePlugin.cachedResponse(
    url: String,
    forceRefresh: Boolean,
    crossinline decode: (String) -> T,
): T = apiResponseCache.getOrPutSuspend(T::class.java.name + ":" + url, forceRefresh) {
    decode(requestBody(url, forceRefresh))
} as T

private suspend fun NhentaiSitePlugin.requestBody(url: String, forceRefresh: Boolean): String {
    val response = try {
        httpClient.getText(
            url = url,
            siteId = SiteId.NHENTAI,
            kind = SiteRequestKind.API,
            allowCache = !forceRefresh,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiteException) {
        throw e
    } catch (e: Exception) {
        throw SiteException.Network(
            message = "nhentai 网络请求失败：${e.message ?: "未知错误"}",
            siteId = SiteId.NHENTAI,
            cause = e,
        )
    }

    response.throwIfNotSuccessfulShared(
        siteId = SiteId.NHENTAI,
        displayName = "nhentai",
        customError = { code, resp, body ->
            when (code) {
                403 -> if (!resp.isChallengeResponse(body)) {
                    SiteException.Forbidden(
                        isChallenge = false,
                        message = "nhentai 暂时拒绝访问，请稍后重试",
                        siteId = SiteId.NHENTAI,
                    )
                } else null
                404 -> SiteException.NotFound(
                    message = "该画廊已被原站移除或不存在",
                    siteId = SiteId.NHENTAI,
                )
                503 -> if (!resp.isChallengeResponse(body)) {
                    SiteException.Network("nhentai 服务暂时不可用：HTTP 503", siteId = SiteId.NHENTAI)
                } else null
                else -> if (code !in setOf(401, 429)) {
                    SiteException.Network("nhentai 读取失败：HTTP $code", siteId = SiteId.NHENTAI)
                } else null
            }
        },
    )
    return response.bodyText()
}

internal fun NhentaiSitePlugin.parseApiJson(body: String): JsonElement {
    return try {
        json.parseToJsonElement(body)
    } catch (e: kotlinx.serialization.SerializationException) {
        throw SiteException.ParseError("nhentai JSON 解析失败：${e.message}", siteId = SiteId.NHENTAI, cause = e)
    }
}
