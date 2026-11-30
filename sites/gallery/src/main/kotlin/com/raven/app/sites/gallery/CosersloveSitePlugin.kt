package com.raven.app.sites.gallery

import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSection
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import org.jsoup.Jsoup

/** Public listing adapter. Album details, search, and directory markup still need verified samples. */
class CosersloveSitePlugin(
    private val httpClient: HttpClientAdapter,
) : SitePlugin, FeedSource, LinkResolver {
    override val descriptor: SiteDescriptor = DESCRIPTOR
    override val feedSource: FeedSource = this
    override val linkResolver: LinkResolver = this

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val request = FeedRequest(siteId = id, section = LATEST, language = language)
        val page = loadFeed(request)
        return HomeFeed(
            siteId = id,
            heroItems = page.items.take(5),
            sections = listOf(FeedSection(LATEST, LATEST_SECTION.title, items = page.items, seeAllRequest = request)),
            primaryFeedPage = page,
            fromCache = page.fromCache,
        )
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val page = request.page.coerceAtLeast(1)
        val normalized = request.copy(page = page)
        val path = feedPath(normalized)
            ?: throw SiteException.Unsupported("Cosers爱 当前列表路由暂不可用", id)
        val url = CosersloveParser.ORIGIN + path
        val response = httpClient.execute(
            SiteHttpRequest(
                url = url,
                siteId = id,
                headers = mapOf("User-Agent" to descriptor.networkProfile.userAgent),
                followRedirects = false,
                allowCookies = false,
                allowRetry = false,
                sessionScope = RequestSessionScope.SITE,
            ),
        )
        val body = response.bodyText()
        val safeUrl = LogRedactor.redactUrl(url)
        val challenged = GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))
        if (challenged || response.code == 403) {
            RavenLog.w("CosersLove", "HTTP ${response.code} challenge=$challenged url=$safeUrl")
            throw SiteException.Forbidden(
                isChallenge = challenged,
                message = if (challenged) "Cosers爱 触发浏览器验证挑战，请稍后重试" else "访问被拒绝 (HTTP 403)",
                siteId = id,
            )
        }
        when (response.code) {
            401 -> {
                RavenLog.w("CosersLove", "HTTP 401 url=$safeUrl")
                throw SiteException.AuthRequired("需要登录验证 (HTTP 401)", id)
            }
            404 -> {
                RavenLog.w("CosersLove", "HTTP 404 url=$safeUrl")
                throw SiteException.NotFound("目标内容不存在 (HTTP 404)", id)
            }
            429 -> {
                RavenLog.w("CosersLove", "HTTP 429 url=$safeUrl")
                throw SiteException.RateLimited(response.retryAfterSeconds, "请求过于频繁，请稍后重试 (HTTP 429)", id)
            }
        }
        if (!response.isSuccessful) {
            RavenLog.w("CosersLove", "HTTP ${response.code} url=$safeUrl")
            throw SiteException.Network("Cosers爱 请求失败 (HTTP ${response.code})", id)
        }

        return CosersloveParser.parseListing(
            document = Jsoup.parse(body, url),
            descriptor = descriptor,
            page = page,
            isHomeArchive = path == "/" || CosersloveParser.pageNumber(path) != null,
            fromCache = response.fromCache,
        )
    }

    override fun canHandle(url: String): Boolean = feedRequestFor(url) != null

    override fun canonicalize(url: String): String? =
        feedRequestFor(url)?.let(::feedPath)?.let { CosersloveParser.ORIGIN + it }

    override fun resolve(url: String): ResolvedLink? = feedRequestFor(url)?.let { ResolvedLink.Feed(it) }

    private fun feedRequestFor(rawUrl: String): FeedRequest? {
        val uri = GalleryUrlUtils.parseUri(rawUrl) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !descriptor.matchesHost(uri.host.orEmpty()) ||
            uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)
        ) return null
        val rawPath = uri.rawPath.orEmpty()
        CosersloveParser.pageNumber(rawPath)?.let { return FeedRequest(id, section = LATEST, page = it) }
        val path = rawPath.removeSuffix("/")
        if (path.isEmpty()) return FeedRequest(id, section = LATEST)
        if (path == "/games") return FeedRequest(id, section = GAMES)

        val section = path.substringAfter('/').substringBefore('/')
        if (section !in FILTER_SECTIONS) return null
        val segment = path.substringAfter("/$section/", "")
        val category = HtmlUrlCleaner.decodeUrlComponent(segment.replace("+", "%2B"))
        val request = FeedRequest(id, section = section, category = category)
        return request.takeIf { feedPath(it) != null }
    }

    private fun feedPath(request: FeedRequest): String? {
        if (!request.query.isNullOrBlank()) return null
        val category = request.category.orEmpty()
        val section = request.section ?: if (category.isEmpty()) LATEST else CATEGORY
        if (section == LATEST && category.isEmpty()) {
            return if (request.page > 1) "/page/${request.page}" else "/"
        }
        // §3.1 confirms pagination only on the home archive. The with-video listing is challenged.
        if (request.page > 1) return null
        return when (section) {
            GAMES -> "/games".takeIf { category.isEmpty() }
            CATEGORY, TAG -> category.takeIf(::isSlug)?.let { "/$section/${HtmlUrlCleaner.encodePathSegment(it)}" }
            COSER -> category.takeIf(CosersloveParser::isUuid)?.let { "/coser/${it.lowercase()}" }
            else -> null
        }
    }

    private fun isSlug(value: String): Boolean = value.isNotBlank() && value != "." && value != ".." &&
        value.none { it == '/' || it == '\\' || it.isISOControl() }

    companion object {
        private const val LATEST = "latest"
        private const val GAMES = "games"
        private const val CATEGORY = "category"
        private const val TAG = "tag"
        private const val COSER = "coser"
        private val FILTER_SECTIONS = setOf(CATEGORY, TAG, COSER)
        private val LATEST_SECTION = SiteSectionSpec(LATEST, "最新图集", mediaKind = MediaKind.PHOTO)

        val DESCRIPTOR = SiteDescriptor(
            id = SiteId("coserslove"),
            displayName = "Cosers爱",
            shortName = "CosersLove",
            primaryKind = MediaKind.PHOTO,
            defaultHost = CosersloveParser.HOST,
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.CHALLENGE_VERIFICATION,
            ),
            sections = listOf(LATEST_SECTION, SiteSectionSpec(GAMES, "发现精选", mediaKind = MediaKind.PHOTO)),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.RAVEN_API_UA,
                referer = "${CosersloveParser.ORIGIN}/",
                mediaReferer = "${CosersloveParser.ORIGIN}/",
                mediaDomains = setOf(CosersloveParser.MEDIA_HOST),
                pageIntervalMs = 600L,
                imageIntervalMs = 150L,
            ),
        )
    }
}
