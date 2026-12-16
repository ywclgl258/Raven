package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.AccountFolder
import com.raven.app.core.sitespi.AccountFolderPage
import com.raven.app.core.sitespi.AccountFolders
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.readAccount
import com.raven.app.core.sitespi.rejectSession
import org.jsoup.Jsoup

/**
 * Feed/search request handling for [EhSharedEngine].
 */

internal suspend fun EhSharedEngine.ehLoadHome(language: ComicLanguage): HomeFeed {
    val page = ehLoadFeed(
        FeedRequest(
            siteId = siteId,
            section = "latest",
            language = language,
            page = 1,
        ),
    )
    return HomeFeed(siteId = siteId, primaryFeedPage = page)
}

internal suspend fun EhSharedEngine.ehLoadFeed(request: FeedRequest): FeedPage = ehExecuteFeed(request)

internal suspend fun EhSharedEngine.ehSearch(request: FeedRequest): FeedPage =
    ehExecuteFeed(request, allowTagExclusions = supportsExcludeTags(request.scope))

private suspend fun EhSharedEngine.ehExecuteFeed(request: FeedRequest, allowTagExclusions: Boolean = false): FeedPage {
    requireAccess()
    val url = feedQuery.resolveFeedUrl(request, allowTagExclusions)
    if (descriptor.sections.none { it.id == request.section && it.requiresAuth }) {
        return validatedFeed(fetchHtmlResponse(url, allowCache = true), url, request)
    }
    return sessionStore.readAccount(siteId) { epoch ->
        withAccountResponse(url, epoch) { response -> validatedFeed(response, url, request) }
    }
}

private suspend fun <T> EhSharedEngine.withAccountResponse(url: String, epoch: Long, parse: (SiteHttpResponse) -> T): T {
    if (!EhSharedEngine.hasValidIdentity(sessionStore.getCookies(accountSiteId))) {
        throw SiteException.AuthRequired("请登录后查看原站列表", siteId)
    }
    val response = fetchHtmlResponse(url, allowCache = false, accountEpoch = epoch)
    if (response.fromCache) throw SiteException.ParseError("请刷新原站账号列表", siteId)
    val target = ComicUrl.parseStrictHttps(response.finalUrl)
    val loginPage = target?.host == descriptor.defaultHost && target.encodedPath == "/bounce_login.php"
    if (loginPage && !response.header("cf-mitigated").equals("challenge", true)) {
        if (!requiresAuthGate) sessionStore.rejectSession(siteId, epoch)
        throw SiteException.AuthRequired(EX_SESSION_EXPIRED, siteId)
    }
    return try {
        parse(response)
    } catch (error: SiteException.AuthRequired) {
        // EX may deny a valid shared login. Only EH's own login form proves expiration here.
        if (!requiresAuthGate && response.finalUrl == url) sessionStore.rejectSession(siteId, epoch)
        throw error
    }
}

internal fun EhSharedEngine.favoriteFolders() = AccountFolders(
    siteId, sessionStore, "收藏分组", MediaKind.COMIC,
    index = { page, epoch ->
        val request = FeedRequest(siteId, section = "favorites")
        val url = feedQuery.resolveFeedUrl(request)
        withAccountResponse(url, epoch) { response ->
            val base = validateFeedResponse(response, url, request)
            val body = response.bodyText()
            val doc = Jsoup.parse(body, base)
            htmlParser.checkAccess(body, doc)
            htmlParser.validateAccountAccess(doc)
            val groups = doc.select("a[href*=favcat], .fp[onclick*=favcat]").mapNotNull { element ->
                val value = if (element.hasAttr("href")) {
                    ComicUrl.parseStrictHttps(element.absUrl("href"))
                        ?.takeIf { it.host == descriptor.defaultHost && it.encodedPath == "/favorites.php" }
                        ?.queryParameter("favcat")
                } else element.attr("onclick").substringAfter("favcat=", "").takeWhile(Char::isDigit)
                val number = value?.singleOrNull()?.takeIf { it in '0'..'9' } ?: return@mapNotNull null
                val name = element.children().lastOrNull()?.text().orEmpty().ifBlank { element.text() }
                AccountFolder(number.toString(), name)
            }
            if (groups.isEmpty() || page != 1) throw SiteException.ParseError("原站未返回收藏分组", siteId)
            AccountFolderPage(groups, page, more = false)
        }
    },
    contents = { id, request, _ -> ehLoadFeed(request.copy(section = "favorites", category = "favcat-$id")) },
)

private fun EhSharedEngine.validatedFeed(response: SiteHttpResponse, url: String, request: FeedRequest): FeedPage {
    val baseUrl = validateFeedResponse(response, url, request)
    val isPopular = feedQuery.isPopularRequest(request)
    val clientLanguage = if (isPopular) request.language else ComicLanguage.ALL
    return parseFeed(
        body = response.bodyText(),
        baseUrl = baseUrl,
        page = request.page.coerceAtLeast(1),
        clientLanguage = clientLanguage,
        heading = feedQuery.feedHeading(request),
    )
}

private fun EhSharedEngine.validateFeedResponse(response: SiteHttpResponse, url: String, request: FeedRequest): String {
    if (response.header("cf-mitigated").equals("challenge", ignoreCase = true)) {
        throw SiteException.Forbidden(true, "原站要求完成浏览器验证", siteId = siteId)
    }
    // An encoded search can exceed the external URL limit. Only our own unchanged first-page
    // request can drop its generated query. Redirects and site-supplied cursors stay strict.
    val target = ComicUrl.parseStrictHttps(response.finalUrl)
        ?: if (response.finalUrl == url && request.cursor.isNullOrBlank()) {
            ComicUrl.parseStrictHttps(url.substringBefore('?'))
        } else null
    if (target?.queryParameter("act").equals("Login", ignoreCase = true)) {
        throw SiteException.AuthRequired("请重新登录后查看原站列表", siteId = siteId)
    }
    if (target == null || !target.matchesEhFeed(descriptor, request.section)) {
        throw SiteException.ParseError("原站返回的地址与当前列表不符，请刷新列表", siteId = siteId)
    }
    if (!target.matchesFavoriteGroup(request)) throw SiteException.ParseError("原站返回了其他收藏分组", siteId)
    return target.toString()
}

internal fun EhSharedEngine.ehSupportedSorts(request: FeedRequest): List<FeedSort> = listOf(FeedSort.NEWEST)

internal fun EhSharedEngine.ehSupportedSearchSorts(scope: SearchScope): List<FeedSort> = listOf(FeedSort.NEWEST)
