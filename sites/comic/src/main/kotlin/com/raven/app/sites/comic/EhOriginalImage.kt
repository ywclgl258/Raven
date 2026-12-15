package com.raven.app.sites.comic

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteOriginalImage
import java.net.URI

private const val ORIGINAL_PATH = "/fullimg.php"
private const val MAX_REFUSAL_TEXT_BYTES = 64 * 1024
private val ORIGINAL_REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)

internal fun isEhOriginalPageResponse(pageUrl: String, finalUrl: String, descriptor: SiteDescriptor): Boolean {
    val page = ehPrimaryUri(pageUrl, descriptor) ?: return false
    val finalPage = ehPrimaryUri(finalUrl, descriptor) ?: return false
    return page.rawPath.trimEnd('/') == finalPage.rawPath.trimEnd('/')
}

internal suspend fun fetchEhOriginalImage(
    page: GalleryPage,
    maxBytes: Long,
    descriptor: SiteDescriptor,
    httpClient: HttpClientAdapter,
    authEpoch: Long,
    requiresAuthGate: Boolean,
    checkAccess: (String) -> Unit,
): SiteOriginalImage {
    val siteId = descriptor.id
    val target = advertisedOriginal(page, descriptor)
        ?: throw SiteException.NotFound("原站没有提供第 ${page.index} 页的有效原图地址", siteId = siteId)
    val response = httpClient.execute(
        SiteHttpRequest(
            url = target.toString(),
            siteId = siteId,
            kind = SiteRequestKind.API,
            headers = mapOf("Referer" to page.pageUrl.trim()),
            followRedirects = false,
            allowCache = false,
            allowRetry = false,
            authEpoch = authEpoch,
            maxResponseBytes = maxBytes,
        ),
    )
    val finalTarget = ehPrimaryUri(response.finalUrl, descriptor)
    if (finalTarget == null || finalTarget.rawPath != ORIGINAL_PATH || finalTarget.rawQuery != target.rawQuery) {
        throw SiteException.Network("原站原图请求返回了意外的地址", siteId = siteId)
    }
    if (response.header("cf-mitigated").equals("challenge", ignoreCase = true)) {
        throw SiteException.Forbidden(true, "原图请求触发浏览器验证挑战", siteId = siteId)
    }
    if (response.code in ORIGINAL_REDIRECT_CODES) {
        val location = response.headers("Location").singleOrNull()
            ?.let { UrlSanitizer.resolveRelative(target.toString(), it) }
            ?.let(::ehHttpsUri)
            ?.takeIf { descriptor.matchesMediaHost(it.host) && !descriptor.matchesRequestHost(it.host) }
            ?: throw SiteException.ParseError("原站返回了无效的原图跳转地址", siteId = siteId)
        val fileName = location.path.substringAfterLast('/')
        if (fileName.equals("509.gif", ignoreCase = true) || fileName.equals("509s.gif", ignoreCase = true)) {
            throw SiteException.QuotaExceeded("原站图片配额已用尽，请稍后重试", siteId = siteId)
        }
        return SiteOriginalImage.Location(location.toString())
    }

    requireEhSuccessfulResponse(response, descriptor, requiresAuthGate)
    val bytes = response.body
    if (response.code != 200 || bytes.size.toLong() > maxBytes) {
        throw SiteException.ParseError("原站未返回大小合规的完整原图", siteId = siteId)
    }
    val declaresText = response.header("Content-Type")?.startsWith("text/", ignoreCase = true) == true
    if (bytes.isEmpty() || declaresText || bytes[0] == '<'.code.toByte()) {
        checkAccess(bytes.decodeToString(endIndex = minOf(bytes.size, MAX_REFUSAL_TEXT_BYTES)))
        throw SiteException.Forbidden(message = "原站未允许下载该原图", siteId = siteId)
    }
    return SiteOriginalImage.Bytes(bytes)
}

private fun advertisedOriginal(page: GalleryPage, descriptor: SiteDescriptor): URI? {
    val source = ehPrimaryUri(page.pageUrl, descriptor) ?: return null
    val pagePath = EhSharedEngine.IMAGE_PATH_REGEX.matchEntire(source.rawPath) ?: return null
    val pageNumber = pagePath.groupValues[3]
    if (page.index <= 0 || pageNumber.toIntOrNull() != page.index) return null
    val target = page.originalImageUrl?.let { ehPrimaryUri(it, descriptor) } ?: return null
    if (target.rawPath != ORIGINAL_PATH) return null
    val params = HtmlUrlCleaner.parseQueryPairs(target.rawQuery)
    if (params.singleOrNull { it.first == "gid" }?.second != pagePath.groupValues[2] ||
        params.singleOrNull { it.first == "page" }?.second != pageNumber ||
        params.singleOrNull { it.first == "key" }?.second.isNullOrBlank()
    ) return null
    return target
}

private fun ehPrimaryUri(raw: String, descriptor: SiteDescriptor): URI? =
    ehHttpsUri(raw)?.takeIf { it.host.equals(descriptor.defaultHost, ignoreCase = true) }

private fun ehHttpsUri(raw: String): URI? = UrlSanitizer.parseUriOrNull(raw)?.takeIf {
    it.scheme.equals("https", ignoreCase = true) && it.host != null &&
        (it.port == -1 || it.port == 443) && it.rawUserInfo == null && it.rawFragment == null
}

internal fun requireEhSuccessfulResponse(response: SiteHttpResponse, descriptor: SiteDescriptor, requiresAuthGate: Boolean) {
    if (requiresAuthGate && (response.code == 401 || response.code == 403)) {
        if (response.code == 403) {
            val body = response.bodyText()
            val isChallenge = response.header("cf-mitigated").equals("challenge", ignoreCase = true) ||
                body.contains("cf-challenge", ignoreCase = true) ||
                body.contains("Just a moment", ignoreCase = true) ||
                body.contains("Checking your browser", ignoreCase = true) ||
                body.contains("DDoS-Guard", ignoreCase = true)
            if (isChallenge) {
                throw SiteException.Forbidden(
                    isChallenge = true,
                    message = "${descriptor.displayName} 触发浏览器验证挑战",
                    siteId = descriptor.id,
                )
            }
        }
        throw SiteException.AuthRequired(
            message = if (response.code == 401) EX_SESSION_EXPIRED else EX_ACCESS_DENIED,
            siteId = descriptor.id,
        )
    }
    if (requiresAuthGate && ComicUrl.parseStrictHttps(response.finalUrl)?.queryParameter("act").equals("Login", ignoreCase = true)) {
        throw SiteException.AuthRequired(message = EX_SESSION_EXPIRED, siteId = descriptor.id)
    }
    response.throwIfNotSuccessful(descriptor.id, descriptor.displayName)
}
