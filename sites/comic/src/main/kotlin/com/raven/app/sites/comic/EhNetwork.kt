package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import java.net.ProtocolException
import kotlinx.coroutines.CancellationException
import org.jsoup.nodes.Document

/**
 * Network fetch and parser-delegation helpers for [EhSharedEngine].
 */

internal fun EhSharedEngine.checkAccess(body: String) = htmlParser.checkAccess(body)

internal fun EhSharedEngine.parseFeed(
    body: String,
    baseUrl: String,
    page: Int,
    clientLanguage: ComicLanguage,
    heading: String,
): FeedPage = htmlParser.parseFeed(body, baseUrl, page, clientLanguage, heading)

internal fun EhSharedEngine.parseGalleryDetail(body: String, canonicalUrl: String): GalleryDetail =
    htmlParser.parseGalleryDetail(body, canonicalUrl)

internal fun EhSharedEngine.parsePreviewLinks(doc: Document): List<GalleryPage> =
    htmlParser.parsePreviewLinks(doc)

internal fun EhSharedEngine.parsePageImage(
    body: String,
    pageUrl: String,
    expectedIndex: Int,
    preferOriginal: Boolean,
): GalleryPage = htmlParser.parsePageImage(body, pageUrl, expectedIndex, preferOriginal)

internal suspend fun EhSharedEngine.fetchHtml(url: String, allowCache: Boolean = true): String =
    fetchHtmlResponse(url, allowCache).bodyText()

internal suspend fun EhSharedEngine.fetchHtmlResponse(url: String, allowCache: Boolean): SiteHttpResponse {
    // The epoch MUST come from the shared account bucket (`accountId`), never from the host
    // identity: importing credentials writes EHENTAI's record, while a feed read is tagged
    // EXHENTAI. Capturing and comparing the same account-scoped counter keeps an in-flight
    // list request valid after import, and still cancels it when the account really switches.
    val expectedEpoch = sessionStore.authEpoch(accountSiteId)
    val response = try {
        httpClient.getText(
            url = url,
            siteId = siteId,
            kind = SiteRequestKind.PAGE,
            allowCache = allowCache,
            authEpoch = expectedEpoch,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiteException) {
        if (e is SiteException.Cancelled) throw e
        if (requiresAuthGate && e is SiteException.Forbidden && !e.isChallenge) {
            throw SiteException.AuthRequired(
                message = "ExHentai 会话已失效或需要官方验证，请重新登录",
                siteId = siteId,
                cause = e,
            )
        }
        throw e
    } catch (e: ProtocolException) {
        if (requiresAuthGate && e.message.orEmpty().contains("follow-up", ignoreCase = true)) {
            throw SiteException.AuthRequired(
                message = "ExHentai 会话已失效或需要官方验证，请重新登录",
                siteId = siteId,
                cause = e,
            )
        }
        throw SiteException.Network(
            message = "${descriptor.displayName} 请求异常：${e.message ?: "重定向错误"}",
            siteId = siteId,
            cause = e,
        )
    } catch (e: Exception) {
        throw SiteException.Network(
            message = "${descriptor.displayName} 网络请求失败：${e.message ?: "未知错误"}",
            siteId = siteId,
            cause = e,
        )
    }

    requireEhSuccessfulResponse(response, descriptor, requiresAuthGate)
    return response
}

internal fun EhSharedEngine.canonicalGalleryUrl(raw: String): String? = ehCanonicalGalleryUrl(raw, descriptor)

internal fun EhSharedEngine.extractPageIndex(raw: String): Int? = ehExtractPageIndex(raw, descriptor)

internal fun EhSharedEngine.previewCacheKey(canonical: String, bucket: Int): String = "$canonical|p=$bucket"
