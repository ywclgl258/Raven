package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.throwIfNotSuccessful as throwIfNotSuccessfulShared
import com.raven.app.sites.comic.HitomiProtocol.MAX_INDEX_BYTES
import kotlinx.coroutines.CancellationException

// -------------------------------------------------------------------------
// Network & Caching Helpers
// -------------------------------------------------------------------------

internal suspend fun HitomiSitePlugin.fetchBinary(
    url: String,
    offset: Long? = null,
    length: Int = 0,
    allowMissing: Boolean = false,
    forceRefresh: Boolean = false,
    parser: SitePageParser? = null,
): HitomiSitePlugin.BinaryPayload {
    val maxBytes = if (offset != null) length else MAX_INDEX_BYTES
    if (maxBytes !in 1..MAX_INDEX_BYTES || (offset != null && offset !in 0L..HitomiSitePlugin.MAX_RANGE_OFFSET)) {
        throw SiteException.ParseError("Hitomi 索引请求范围无效", siteId = SiteId.HITOMI)
    }
    val rangeHeader = offset?.let { "bytes=$it-${it + length - 1}" }
    val result = try {
        val request = SiteHttpRequest(
            url = url,
            siteId = SiteId.HITOMI,
            kind = SiteRequestKind.API,
            rangeHeader = rangeHeader,
            allowCache = !forceRefresh && rangeHeader == null,
        )
        if (parser != null && rangeHeader == null) parser.fetch(httpClient, request)
        else SiteParsedResponse(httpClient.execute(request), null)
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiteException) {
        throw e
    } catch (e: Exception) {
        throw SiteException.Network(
            message = "Hitomi 网络请求失败：${e.message ?: "未知错误"}",
            siteId = SiteId.HITOMI,
            cause = e,
        )
    }

    val response = result.response
    if (allowMissing && response.code in setOf(404, 416)) {
        return HitomiSitePlugin.BinaryPayload(ByteArray(0), 0L)
    }
    response.throwIfNotSuccessfulShared(
        siteId = SiteId.HITOMI,
        displayName = "Hitomi",
        challengeDetector = { _, _ -> false },
        customError = { code, resp, _ ->
            when (code) {
                429 -> SiteException.RateLimited(
                    retryAfterSeconds = resp.retryAfterSeconds,
                    message = "Hitomi 请求频率已受限，请稍后重试",
                    siteId = SiteId.HITOMI,
                )
                403 -> SiteException.Forbidden(
                    message = "Hitomi 暂时拒绝访问，请检查网络或重试此页",
                    siteId = SiteId.HITOMI,
                )
                404 -> SiteException.NotFound(
                    message = "Hitomi 画廊或索引不存在，请刷新后重试",
                    siteId = SiteId.HITOMI,
                )
                else -> SiteException.Network("Hitomi 读取失败：HTTP $code", siteId = SiteId.HITOMI)
            }
        },
    )

    val bytes = response.body
    if (bytes.size > maxBytes) {
        throw SiteException.ParseError("Hitomi 索引过大，请使用更具体的查询", siteId = SiteId.HITOMI)
    }

    val contentRangeMatch = response.contentRange?.let { HitomiSitePlugin.CONTENT_RANGE_REGEX.matchEntire(it.trim()) }
    if (offset != null) {
        val rangeStart = contentRangeMatch?.groupValues?.get(1)?.toLongOrNull()
        val rangeEnd = contentRangeMatch?.groupValues?.get(2)?.toLongOrNull()
        val rangeTotal = contentRangeMatch?.groupValues?.get(3)?.toLongOrNull()
        if (response.code != 206 || rangeStart != offset || rangeEnd == null || rangeTotal == null) {
            throw SiteException.ParseError("Hitomi 服务器未返回正确索引分段（需 HTTP 206）", siteId = SiteId.HITOMI)
        }
        val expectedLen = rangeEnd - offset + 1L
        if (bytes.size.toLong() != expectedLen) {
            throw SiteException.ParseError("Hitomi 索引分段长度不完整", siteId = SiteId.HITOMI)
        }
        return HitomiSitePlugin.BinaryPayload(bytes, rangeTotal)
    }

    val totalBytes = contentRangeMatch?.groupValues?.get(3)?.toLongOrNull() ?: bytes.size.toLong()
    return HitomiSitePlugin.BinaryPayload(bytes, totalBytes, result.parsedFrame)
}

internal suspend fun HitomiSitePlugin.fetchRouting(forceRefresh: Boolean): HitomiSitePlugin.RoutingConfig {
    return routingCache.getOrPutSuspend(HitomiSitePlugin.ROUTING_CACHE_KEY, forceRefresh) {
        val script = fetchBinary("${HitomiSitePlugin.CDN_BASE}/gg.js", forceRefresh = forceRefresh, parser = SitePageParser(312))
        HitomiProtocol.parseGgRouting(script.bytes.toString(Charsets.UTF_8), script.parsedFrame)
    }
}

internal suspend fun HitomiSitePlugin.fetchGalleryInfo(id: String, forceRefresh: Boolean): HitomiGalleryInfo {
    return detailCache.getOrPutSuspend(id, forceRefresh) {
        val script = fetchBinary("${HitomiSitePlugin.CDN_BASE}/galleries/$id.js", forceRefresh = forceRefresh, parser = SitePageParser(368) { int(-1) })
        parser.parseGalleryInfoScript(script.bytes.toString(Charsets.UTF_8), id, script.parsedFrame)
    }
}

internal fun HitomiSitePlugin.parseGalleryInfoScript(script: String, expectedId: String): HitomiGalleryInfo =
    parser.parseGalleryInfoScript(script, expectedId)

internal fun HitomiSitePlugin.parseGallerySummary(
    obj: HitomiGalleryInfo,
    routing: HitomiSitePlugin.RoutingConfig,
): MediaItem =
    parser.parseGallerySummary(obj, routing)

internal fun HitomiSitePlugin.parseGalleryDetail(
    obj: HitomiGalleryInfo,
    routing: HitomiSitePlugin.RoutingConfig,
): GalleryDetail =
    parser.parseGalleryDetail(obj, routing)

internal fun HitomiSitePlugin.parsePageImage(
    obj: HitomiGalleryInfo,
    page: Int,
    routing: HitomiSitePlugin.RoutingConfig,
): GalleryPage =
    parser.parsePageImage(obj, page, routing)
