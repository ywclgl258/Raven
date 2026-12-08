package com.raven.app.sites.gallery

import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** HTTP document fetching and content-page caching for [WordPressPhotoEngine]. */

internal const val PHOTO_ENGINE_LOG_TAG = "PhotoEngine"

/** Coroutines per wave; keeps peak live page objects bounded while saturating the 3-slot semaphore. */
private const val CONTENT_PAGE_BATCH_SIZE = 6

/** Concurrent in-flight content-page requests (network politeness ceiling). */
private const val CONTENT_PAGE_CONCURRENCY = 3

internal suspend fun WordPressPhotoEngine.fetchDocument(
    url: String,
    headers: Map<String, String> = emptyMap(),
    allowCache: Boolean = true,
): Pair<Document, Boolean> {
    val siteId = descriptor.id
    val response = httpClient.getText(
        url = url,
        siteId = siteId,
        kind = SiteRequestKind.PAGE,
        headers = headers,
        allowCache = allowCache,
    )
    val body = response.bodyText()
    val cfMitigated = response.header("cf-mitigated")
    val safeUrl = LogRedactor.redactUrl(url)
    when (response.code) {
        in 200..299 -> {
            if (GalleryUrlUtils.isChallengeHtml(body, cfMitigated)) {
                RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} browser challenge on 2xx url=$safeUrl")
                throw SiteException.Forbidden(
                    isChallenge = true,
                    message = "${descriptor.displayName} 触发了浏览器验证，请稍后重试或调整网络",
                    siteId = siteId,
                )
            }
            val effectiveBase = response.finalUrl.ifBlank { url }
            return Jsoup.parse(body, effectiveBase) to response.fromCache
        }
        404 -> {
            RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} HTTP 404 url=$safeUrl")
            throw SiteException.NotFound("目标内容不存在 (HTTP 404)", siteId)
        }
        401 -> {
            RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} HTTP 401 url=$safeUrl")
            throw SiteException.AuthRequired("需要登录验证 (HTTP 401)", siteId)
        }
        403 -> {
            val challenged = GalleryUrlUtils.isChallengeHtml(body, cfMitigated)
            RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} HTTP 403 challenge=$challenged url=$safeUrl")
            throw SiteException.Forbidden(
                isChallenge = challenged,
                message = if (challenged) "${descriptor.displayName} 触发浏览器验证挑战 (HTTP 403)" else "访问被拒绝 (HTTP 403)",
                siteId = siteId,
            )
        }
        429 -> {
            RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} HTTP 429 url=$safeUrl")
            throw SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "请求过于频繁，请稍后重试 (HTTP 429)",
                siteId = siteId,
            )
        }
        else -> {
            RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} HTTP ${response.code} url=$safeUrl")
            throw SiteException.Network("${descriptor.displayName} 请求失败 (HTTP ${response.code})", siteId)
        }
    }
}

internal suspend fun WordPressPhotoEngine.fetchContentPagesInBatches(
    canonical: String,
    contentPageCount: Int,
): Map<Int, ExtractedImages> {
    val engine = this
    val semaphore = Semaphore(CONTENT_PAGE_CONCURRENCY)
    val result = LinkedHashMap<Int, ExtractedImages>(contentPageCount)
    for (windowStart in 2..contentPageCount step CONTENT_PAGE_BATCH_SIZE) {
        val windowEnd = (windowStart + CONTENT_PAGE_BATCH_SIZE - 1).coerceAtMost(contentPageCount)
        val batch = coroutineScope {
            val deferreds = (windowStart..windowEnd).map { contentPage ->
                async {
                    semaphore.withPermit {
                        contentPage to engine.loadAndCacheContentPage(canonical, contentPage, forceReload = false)
                    }
                }
            }
            deferreds.awaitAll()
        }
        batch.forEach { (contentPage, extracted) -> result[contentPage] = extracted }
    }
    return result
}

internal suspend fun WordPressPhotoEngine.loadDirectoryEntries(
    dirConfig: DirectoryConfig,
    section: String,
    page: Int,
    query: String?,
): List<DirectoryEntry> {
    val url = dirConfig.urlBuilder(descriptor.baseUrl, section, page.coerceAtLeast(1), query)
        ?: return emptyList()
    val (doc, _) = this.fetchDocument(url)
    val entries = dirConfig.parser(doc, descriptor)
    if (entries.isEmpty() && !looksEmpty(doc)) {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} directory empty section=$section url=${LogRedactor.redactUrl(url)}")
        throw SiteException.ParseError(
            message = "${descriptor.displayName} 目录未返回可识别条目",
            siteId = descriptor.id,
        )
    }
    return entries
}

internal suspend fun WordPressPhotoEngine.fetchPostDocument(canonical: String, contentPage: Int): Document {
    val siteId = descriptor.id
    val rule = config.postUrlRule
    val url = rule.contentPageUrlBuilder(canonical, contentPage)
    // Only retain article content in the engine cache, after checking the response identity.
    val (doc, _) = this.fetchDocument(url, allowCache = false)
    if (!rule.matchesContentPage(doc.location(), canonical, contentPage, descriptor)) {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${siteId.value} unexpected post or page redirect url=${LogRedactor.redactUrl(url)}")
        throw SiteException.ParseError("${descriptor.displayName} 图集跳转到其他作品或分页", siteId)
    }
    return doc
}

internal suspend fun WordPressPhotoEngine.loadAndCacheContentPage(
    canonical: String,
    contentPage: Int,
    forceReload: Boolean,
): ExtractedImages {
    val key = this.cacheKey(canonical, contentPage)
    if (!forceReload) {
        contentPageCache.get(key)?.let { return it }
    }
    val doc = this.fetchPostDocument(canonical, contentPage)
    val extracted = detailParser.extractImagesWithThumbs(doc)
    if (extracted.images.isNotEmpty()) {
        contentPageCache.put(key, extracted)
    }
    return extracted
}

internal fun WordPressPhotoEngine.cacheKey(canonical: String, contentPage: Int): String =
    "${descriptor.id.value}|$canonical|$contentPage"
