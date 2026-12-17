package com.raven.app.sites.comic

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteOriginalImageSource
import com.raven.app.core.sitespi.SiteSessionStore

/**
 * Shared protocol engine powering both [EhentaiSitePlugin] and [ExhentaiSitePlugin].
 * Encapsulates forum WebView/cookie authentication, `nw=1` injection, `f_cats` XOR bitmasking,
 * `#unext` cursor pagination, paginated gallery preview loading, `fullimg.php` original resolution,
 * and `?nl=` reload recovery.
 */
class EhSharedEngine(

    val descriptor: SiteDescriptor,
    internal val httpClient: HttpClientAdapter,
    internal val sessionStore: SiteSessionStore,
    override val requiresAuthGate: Boolean,
) : FeedSource, GallerySource, SearchSource, AuthProvider, LinkResolver {
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ENGLISH_DOMINANT)


    internal val siteId: SiteId = descriptor.id
    internal val discussion = galleryDiscussion(galleryComments())

    // E-Hentai and ExHentai share one account identity (same forum cookies), so all session
    // reads/writes for either host resolve to the same storage bucket.
    internal val accountSiteId: SiteId = descriptor.id.accountId

    internal val previewPageCache = LruCache<String, List<GalleryPage>>(maxEntries = 64)
    internal val linkResolver = EhLinkResolver(descriptor, siteId)
    internal val feedQuery = EhFeedQuery(descriptor, siteId)
    internal val htmlParser = EhHtmlParser(descriptor, siteId, requiresAuthGate, linkResolver)

    override val mode: AuthMode = AuthMode.WebViewCookie(
        loginUrl = OFFICIAL_LOGIN_URL,
        targetUrl = "https://${descriptor.defaultHost}/",
        allowedHosts = ALLOWED_AUTH_HOSTS,
        requiredCookies = REQUIRED_COOKIES,
        optionalCookies = OPTIONAL_COOKIES,
    )

    override val supportedScopes = setOf(
        SearchScope.ALL,
        SearchScope.TAG,
        SearchScope.AUTHOR,
        SearchScope.CHARACTER,
    )

    override val supportedFilters = SUPPORTED_FILTERS

    override val supportsExcludeTags: Boolean = true

    override val rejectCrossHostImageRedirect: Boolean = true

    override val originalImageSource: SiteOriginalImageSource = SiteOriginalImageSource { page, maxBytes ->
        val expectedEpoch = sessionStore.authEpoch(accountSiteId)
        requireAccess()
        fetchEhOriginalImage(page, maxBytes, descriptor, httpClient, expectedEpoch, requiresAuthGate, htmlParser::checkAccess)
    }

    // -------------------------------------------------------------------------
    // AuthProvider
    // -------------------------------------------------------------------------

    internal fun requireAccess() {
        if (requiresAuthGate && !hasValidIdentity(sessionStore.getCookies(accountSiteId))) {
            throw SiteException.AuthRequired(
                message = "ExHentai 必须登录并具备账号权限；未登录可能只显示白屏",
                siteId = siteId,
            )
        }
    }

    override fun defaultCookies(host: String) = ehDefaultCookies(host)
    override suspend fun currentAuthState() = ehCurrentAuthState()
    override suspend fun logout() = ehLogout()
    override suspend fun importCookies(cookies: Map<String, String>) = ehImportCookies(cookies)
    suspend fun importCookieHeader(rawHeader: String) = ehImportCookieHeader(rawHeader)

    // -------------------------------------------------------------------------
    // FeedSource & SearchSource
    // -------------------------------------------------------------------------

    override suspend fun loadHome(language: ComicLanguage) = ehLoadHome(language)
    override suspend fun loadFeed(request: FeedRequest) = ehLoadFeed(request)
    override suspend fun search(request: FeedRequest) = ehSearch(request)
    override fun supportedSorts(request: FeedRequest) = ehSupportedSorts(request)
    override fun supportedSearchSorts(scope: SearchScope) = ehSupportedSearchSorts(scope)

    fun resolveFeedUrl(request: FeedRequest): String = feedQuery.resolveFeedUrl(request)

    // -------------------------------------------------------------------------
    // GallerySource
    // -------------------------------------------------------------------------

    override suspend fun loadGalleryDetail(url: String) = ehLoadGalleryDetail(url)
    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ) = ehLoadGalleryPage(detail, pageIndex, forceReload)
    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ) = ehResolvePageImage(pageUrl, preferOriginal, forceReload)
    override fun reloadUrlOnError(cause: SiteException, page: GalleryPage) = ehReloadUrlOnError(cause, page)

    // -------------------------------------------------------------------------
    // LinkResolver (delegated to EhLinkResolver)
    // -------------------------------------------------------------------------

    override fun canHandle(url: String): Boolean = linkResolver.canHandle(url)

    override fun canonicalize(url: String): String? = linkResolver.canonicalize(url)

    override fun resolve(url: String) = linkResolver.resolve(url)

    companion object {
        const val OFFICIAL_LOGIN_URL: String = "https://forums.e-hentai.org/index.php?act=Login"
        const val ALL_CATEGORIES_MASK: Int = 1023

        val ALLOWED_AUTH_HOSTS: Set<String> = setOf(
            "forums.e-hentai.org",
            "e-hentai.org",
            "exhentai.org",
            "www.e-hentai.org",
            "www.exhentai.org",
        )

        val REQUIRED_COOKIES: Set<String> = setOf("ipb_member_id", "ipb_pass_hash")
        val OPTIONAL_COOKIES: Set<String> = setOf("igneous", "sk")
        val ALLOWED_SESSION_COOKIES: Set<String> = REQUIRED_COOKIES + OPTIONAL_COOKIES

        val CATEGORIES: LinkedHashMap<String, String> = linkedMapOf(
            "2" to "同人志",
            "4" to "漫画",
            "8" to "画师 CG",
            "16" to "游戏 CG",
            "512" to "西方作品",
            "256" to "非成人",
            "32" to "图集",
            "64" to "Cosplay",
            "128" to "真人",
            "1" to "其他",
        )

        val SUPPORTED_FILTERS: Set<AdvancedFilterField> = setOf(
            AdvancedFilterField.INCLUDE_TAGS,
            AdvancedFilterField.EXCLUDE_TAGS,
            AdvancedFilterField.CATEGORY,
            AdvancedFilterField.PAGES,
            AdvancedFilterField.RATING,
            AdvancedFilterField.LANGUAGE,
        )

        val CAPABILITIES: Set<SiteCapability> = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.SEARCH,
            SiteCapability.ADVANCED_SEARCH,
            SiteCapability.TAGS,
            SiteCapability.AUTHORS,
            SiteCapability.CHARACTERS,
            SiteCapability.COMMENTS,
            SiteCapability.AUTH,
            SiteCapability.COOKIE_IMPORT,
            SiteCapability.LANGUAGE_FILTER,
            SiteCapability.ORIGINAL_IMAGES,
            SiteCapability.NATIVE_GALLERY_ARCHIVES,
            SiteCapability.LISTING_TAGS,
            SiteCapability.SERVER_EXCLUDE_TAGS,
        )

        internal val GALLERY_PATH_REGEX = Regex("^/g/(\\d+)/([a-fA-F0-9]+)/?$")
        internal val IMAGE_PATH_REGEX = Regex("^/s/([a-fA-F0-9]+)/(\\d+)-(\\d+)/?$")
        private val PASS_HASH_REGEX = Regex("^[A-Za-z0-9_-]{16,128}$")
        internal val CSS_URL_REGEX = Regex("""url\(\s*['"]?([^)'"\s]+)""")
        internal val STYLE_WIDTH_REGEX = Regex("""width\s*:\s*(\d+)px""", RegexOption.IGNORE_CASE)
        internal val STYLE_HEIGHT_REGEX = Regex("""height\s*:\s*(\d+)px""", RegexOption.IGNORE_CASE)

        fun computeFCats(categoryBit: Int): Int = ALL_CATEGORIES_MASK xor categoryBit

        fun resolveCategoryKey(raw: String?): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (trimmed in CATEGORIES) return trimmed
            CATEGORIES.entries.firstOrNull { it.value.equals(trimmed, ignoreCase = true) }?.let { return it.key }
            return EH_CATEGORY_ALIASES[trimmed.lowercase()]
        }

        fun buildLanguageTerms(language: ComicLanguage): List<String> {
            val keys = language.languageKeys()
            if (keys.isEmpty()) return emptyList()
            val prefix = if (keys.size > 1) "~" else ""
            return keys.map { "${prefix}language:$it$" }
        }

        fun hasValidIdentity(cookies: Map<String, String>): Boolean {
            val memberId = cookies["ipb_member_id"]?.trim()?.toLongOrNull() ?: return false
            val passHash = cookies["ipb_pass_hash"]?.trim() ?: return false
            return memberId > 0L && PASS_HASH_REGEX.matches(passHash)
        }

        fun parseCookieHeader(raw: String): Map<String, String> {
            val cleaned = raw.trim().replaceFirst(Regex("^cookie:\\s*", RegexOption.IGNORE_CASE), "")
            val out = LinkedHashMap<String, String>()
            for (part in cleaned.split(';')) {
                val pair = part.trim().split('=', limit = 2)
                if (pair.size == 2) {
                    val name = pair[0].trim()
                    val value = pair[1].trim()
                    if (name in ALLOWED_SESSION_COOKIES && value.isNotEmpty()) {
                        out[name] = value
                    }
                }
            }
            return out
        }

        fun isValidCookieValue(value: String): Boolean =
            value.isNotEmpty() && value.all { it.code in 33..126 && it != ';' }

        fun buildDescriptor(
            id: SiteId,
            displayName: String,
            defaultHost: String,
            accessNote: String? = null,
            requiresAuthGate: Boolean = false,
        ) = ehBuildDescriptor(id, displayName, defaultHost, accessNote, requiresAuthGate)
    }
}
