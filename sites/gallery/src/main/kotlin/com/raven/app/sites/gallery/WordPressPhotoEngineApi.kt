package com.raven.app.sites.gallery

import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.filterDirectory
import com.raven.app.core.sitespi.throwIfNotSuccessful
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** HTTP document fetching and content-page caching for [WordPressPhotoEngine]. */

internal const val PHOTO_ENGINE_LOG_TAG = "PhotoEngine"

/** Coroutines per wave; keeps peak live page objects bounded while saturating the 3-slot semaphore. */
private const val CONTENT_PAGE_BATCH_SIZE = 6

/** Concurrent in-flight content-page requests (network politeness ceiling). */
private const val CONTENT_PAGE_CONCURRENCY = 3

internal class GalleryHttpPage(
    val html: String,
    val location: String,
    val fromCache: Boolean,
    val parsedFrame: ByteArray? = null,
)

internal suspend fun WordPressPhotoEngine.fetchPage(
    url: String,
    headers: Map<String, String> = emptyMap(),
    allowCache: Boolean = true,
    timeoutMs: Long? = null,
    parser: SitePageParser? = null,
): GalleryHttpPage {
    val siteId = descriptor.id
    val request = SiteHttpRequest(
        url, siteId, headers = headers, allowCache = allowCache, timeoutMs = timeoutMs,
        allowCookies = config.allowCookies,
    )
    val result = parser?.fetch(httpClient, request)
    val response = result?.response ?: httpClient.execute(request)
    val body = response.bodyText()
    val cfMitigated = response.header("cf-mitigated")
    val safeUrl = LogRedactor.redactUrl(url)
    if (GalleryUrlUtils.isChallengeHtml(body, cfMitigated)) {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} browser challenge on ${response.code} url=$safeUrl")
        throw SiteException.Forbidden(
            isChallenge = true,
            message = "${descriptor.displayName} 需安全验证 (HTTP ${response.code})",
            siteId = siteId,
        )
    }
    response.throwIfNotSuccessful(
        siteId = siteId,
        displayName = descriptor.displayName,
        bodyText = body,
        challengeDetector = { _, _ -> false },
        customError = { code, resp, _ ->
            RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} HTTP $code url=$safeUrl")
            when (code) {
                404 -> SiteException.NotFound("目标内容不存在 (HTTP 404)", siteId)
                401 -> SiteException.AuthRequired("需要登录验证 (HTTP 401)", siteId)
                403 -> SiteException.Forbidden(
                    isChallenge = false,
                    message = "访问被拒绝 (HTTP 403)",
                    siteId = siteId,
                )
                429 -> SiteException.RateLimited(
                    retryAfterSeconds = resp.retryAfterSeconds,
                    message = "请求过于频繁，请稍后重试 (HTTP 429)",
                    siteId = siteId,
                )
                else -> SiteException.Network("${descriptor.displayName} 请求失败 (HTTP $code)", siteId)
            }
        },
    )
    return GalleryHttpPage(body, response.finalUrl.ifBlank { url }, response.fromCache, result?.parsedFrame)
}

internal suspend fun <T> fetchAlbumPages(contentPageCount: Int, load: suspend (Int) -> T): Map<Int, T> {
    val semaphore = Semaphore(CONTENT_PAGE_CONCURRENCY)
    val result = LinkedHashMap<Int, T>(contentPageCount)
    for (windowStart in 2..contentPageCount step CONTENT_PAGE_BATCH_SIZE) {
        val windowEnd = (windowStart + CONTENT_PAGE_BATCH_SIZE - 1).coerceAtMost(contentPageCount)
        val batch = coroutineScope {
            val deferreds = (windowStart..windowEnd).map { contentPage ->
                async {
                    semaphore.withPermit {
                        contentPage to load(contentPage)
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
    val requestedPage = page.coerceAtLeast(1)
    val url = dirConfig.urlBuilder(descriptor.baseUrl, section, requestedPage, query)
        ?: return emptyList()
    val source = try {
        fetchPage(url, parser = epicDirectoryParser(url))
    } catch (error: SiteException.NotFound) {
        // Index pages past the last page are simply the end of the directory.
        if (requestedPage > 1) return emptyList()
        throw error
    }
    val directory = source.rustDirectory(descriptor)
    // The characters index has no server-side name filter, so its search box matches locally.
    val nameFilter = query?.trim()?.takeIf { it.isNotEmpty() && section.startsWith("characters", ignoreCase = true) }
    val entries = directory?.entries.orEmpty().filterDirectory(nameFilter, includeId = false)
    if (directory == null || (entries.isEmpty() && nameFilter == null && !directory.explicitlyEmpty)) {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} directory empty section=$section url=${LogRedactor.redactUrl(url)}")
        throw SiteException.ParseError(
            message = "${descriptor.displayName} 目录未返回可识别条目",
            siteId = descriptor.id,
        )
    }
    return entries
}

internal suspend fun WordPressPhotoEngine.fetchPostPage(
    canonical: String,
    contentPage: Int,
    parser: SitePageParser? = null,
): GalleryHttpPage {
    val siteId = descriptor.id
    val rule = config.postUrlRule
    val url = rule.contentPageUrlBuilder(canonical, contentPage)
    // Only retain article content in the engine cache, after checking the response identity.
    val page = fetchPage(url, allowCache = false, parser = parser)
    if (!rule.matchesContentPage(page.location, canonical, contentPage, descriptor)) {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${siteId.value} unexpected post or page redirect url=${LogRedactor.redactUrl(url)}")
        throw SiteException.ParseError("${descriptor.displayName} 图集跳转到其他作品或分页", siteId)
    }
    return page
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
    val spec = config.imageSpec
    val mode = if (descriptor.id == SiteId.FOAMGIRL) 1 else 0
    val parser = when (spec) {
        is ImageExtractionSpec.NextJsRscUuidPayload -> articleParser()
        is ImageExtractionSpec.DomImages -> imageNodeParser(spec, mode)
    }
    val page = fetchPostPage(canonical, contentPage, parser)
    val extracted = when (spec) {
        is ImageExtractionSpec.NextJsRscUuidPayload -> rustArticle(page, canonical)?.media
        is ImageExtractionSpec.DomImages -> {
            val parsed = page.rustImageNodes(spec, mode)
            // A recognized empty footer is valid for exact multiples of the 4KHD block size.
            when {
                parsed == null -> null
                parsed.nodes.isEmpty() -> ExtractedImages(emptyList(), emptyList())
                else -> detailParser.readImages(spec, parsed)
            }
        }
    }
    if (extracted == null) {
        throw SiteException.ParseError("${descriptor.displayName} 第 $contentPage 分页未找到图片", descriptor.id)
    }
    if (extracted.images.isNotEmpty()) {
        contentPageCache.put(key, extracted)
    }
    return extracted
}

internal fun WordPressPhotoEngine.cacheKey(canonical: String, contentPage: Int): String =
    "${descriptor.id.value}|$canonical|$contentPage"
