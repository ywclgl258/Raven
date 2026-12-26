package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.FeedTitles
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException

internal fun BaozimhSitePlugin.matchesContentHost(host: String): Boolean =
    descriptor.matchesHost(host) || host in mirrorRouter.candidateHosts()

internal suspend fun <T> BaozimhSitePlugin.withMirror(block: suspend (host: String) -> T): T {
    val mirrors = mirrorRouter.candidateHosts()
    val routeKey = httpClient.currentRouteKey(mirrors.map { "https://$it" })
    val preferred = mirrorRouter.activeHost(routeKey)
    val ordered = buildList {
        if (preferred.isNotBlank()) add(preferred)
        mirrors.forEach { if (it !in this) add(it) }
    }.take(BaozimhSitePlugin.MAX_MIRROR_ATTEMPTS)

    var lastError: Throwable? = null
    for (host in ordered) {
        try {
            val result = block(host)
            mirrorRouter.reportHostSuccess(host, routeKey)
            return result
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            mirrorRouter.reportHostFailure(host, routeKey, error)
            lastError = error
        }
    }
    throw lastError ?: SiteException.Network("包子漫畫所有镜像节点均不可用", siteId = SiteId.BAOZIMH)
}

internal suspend fun BaozimhSitePlugin.fetchParsedPage(url: String, host: String, op: Int): SiteParsedResponse {
    val request = SiteHttpRequest(
        url = url,
        siteId = SiteId.BAOZIMH,
        kind = SiteRequestKind.PAGE,
        headers = mapOf("Referer" to "https://$host/"),
    )
    val result = try {
        SitePageParser(op).fetch(httpClient, request)
    } catch (ce: CancellationException) {
        throw ce
    } catch (se: SiteException) {
        throw se
    } catch (e: Exception) {
        throw SiteException.Network(
            message = "包子漫畫网络请求失败：${e.message ?: "未知错误"}",
            siteId = SiteId.BAOZIMH,
            cause = e,
        )
    }
    if (!result.isSuccessful) checkedBody(result.response)
    return result
}

internal fun BaozimhSitePlugin.checkedBody(response: SiteHttpResponse): String {
    val body = response.bodyText()
    if (response.code == 403) {
        val isGatekeeper = response.header("x-gatekeeper-challenge").equals("required", ignoreCase = true) ||
            body.contains("challenge_required", ignoreCase = true) ||
            body.contains("cf-challenge", ignoreCase = true) ||
            body.contains("Just a moment", ignoreCase = true)
        throw SiteException.Forbidden(
            isChallenge = isGatekeeper,
            message = if (isGatekeeper) "包子漫畫当前节点触发浏览器验证挑战，请切换网络或镜像" else "包子漫畫拒绝访问（HTTP 403）",
            siteId = SiteId.BAOZIMH,
        )
    }
    response.throwIfNotSuccessful(SiteId.BAOZIMH, descriptor.displayName)
    return body
}

internal fun BaozimhSitePlugin.applyImageCdn(rawUrl: String, cdnIdx: Int): String {
    val mode = BaozimhSitePlugin.IMAGE_CDN_MODES[cdnIdx.coerceIn(0, BaozimhSitePlugin.IMAGE_CDN_MODES.lastIndex)]
    val parsed = ComicUrl.parse(rawUrl) ?: return rawUrl
    val host = parsed.host
    return when (mode) {
        "direct" -> rawUrl
        "baozicdn" -> if (host.endsWith(".baozimh.com")) {
            parsed.withHost(host.removeSuffix(".baozimh.com") + ".baozicdn.com").toString()
        } else {
            parsed.withHost("s1.baozicdn.com").toString()
        }
        "baozimh" -> if (host.endsWith(".baozicdn.com")) {
            parsed.withHost(host.removeSuffix(".baozicdn.com") + ".baozimh.com").toString()
        } else {
            parsed.withHost("s1.baozimh.com").toString()
        }
        else -> parsed.withHost(mode).toString()
    }
}

internal fun BaozimhSitePlugin.pageAddress(comicId: String, slot: String, pageIndex: Int, cdnIdx: Int): String {
    val base = "${descriptor.baseUrl}/comic/chapter/$comicId/$slot.html"
    return if (cdnIdx > 0) "$base?cdn=$cdnIdx#$pageIndex" else "$base#$pageIndex"
}

internal fun BaozimhSitePlugin.parseCdnIndex(url: String): Int =
    ComicUrl.parse(url)?.queryParameter("cdn")?.toIntOrNull()
        ?.coerceIn(0, BaozimhSitePlugin.IMAGE_CDN_MODES.lastIndex) ?: 0

internal fun BaozimhSitePlugin.extractComicId(url: String): String? {
    val parsed = ComicUrl.parse(url) ?: return null
    val segments = parsed.pathSegments
    val idx = segments.indexOf("comic")
    if (idx >= 0) {
        val candidate = segments.getOrNull(idx + 1)?.takeIf { it.isNotBlank() }
        if (candidate != null && candidate != "chapter") return candidate
    }
    return parsed.queryParameter("comic_id")?.takeIf { it.isNotBlank() }
}

internal fun BaozimhSitePlugin.parseChapterIdentity(url: String): Pair<String, String>? {
    val parsed = ComicUrl.parse(url) ?: return null
    val qComic = parsed.queryParameter("comic_id")?.takeIf { it.isNotBlank() }
    if (qComic != null) {
        val sec = parsed.queryParameter("section_slot")?.takeIf { it.isNotBlank() } ?: return null
        val ch = parsed.queryParameter("chapter_slot")?.takeIf { it.isNotBlank() } ?: return null
        return qComic to "${sec}_${ch}"
    }
    val segments = parsed.pathSegments
    val idx = segments.indexOf("chapter")
    if (idx >= 0 && idx + 2 < segments.size) {
        val comicId = segments[idx + 1].takeIf { it.isNotBlank() } ?: return null
        val file = segments[idx + 2].substringBefore('.').takeIf { it.isNotBlank() } ?: return null
        val parts = file.split('_')
        val slot = if (parts.size >= 2) "${parts[0]}_${parts[1]}" else file
        return comicId to slot
    }
    return null
}

internal fun BaozimhSitePlugin.sectionTitle(section: String): String =
    FeedTitles.sectionTitle(BaozimhSitePlugin.SECTIONS, section, "热门漫画")
