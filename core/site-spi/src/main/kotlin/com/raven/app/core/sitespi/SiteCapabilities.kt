package com.raven.app.core.sitespi

import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow

interface FeedSource {
    /** Explicit opt-in for separate public home streams. An empty set keeps the original single home. */
    val supportedHomeKinds: Set<MediaKind> get() = emptySet()
    suspend fun loadHome(language: ComicLanguage = ComicLanguage.ALL): HomeFeed
    suspend fun loadHome(language: ComicLanguage, mediaKind: MediaKind): HomeFeed = loadHome(language)
    /**
     * Emits the primary home feed as soon as the first request completes, followed by
     * enriched snapshots when optional secondary shelves finish loading.
     */
    fun homeUpdates(language: ComicLanguage = ComicLanguage.ALL, mediaKind: MediaKind? = null): Flow<HomeFeed> = flow {
        emit(if (mediaKind == null) loadHome(language) else loadHome(language, mediaKind))
    }
    suspend fun loadFeed(request: FeedRequest): FeedPage
    fun supportedSorts(request: FeedRequest): List<FeedSort> = listOf(FeedSort.NEWEST)
}

/**
 * Emits a first-paint [HomeFeed] immediately once [loadPrimary] completes (claiming the zero-wait
 * pacer slot first), then emits an enriched [HomeFeed] if [loadSecondary] yields data.
 */
fun <P, S> progressiveHomeFeed(
    concurrent: Boolean = true,
    loadPrimary: suspend () -> P,
    loadSecondary: suspend () -> S?,
    assemble: (primary: P, secondary: S?) -> HomeFeed,
): Flow<HomeFeed> = if (concurrent) {
    channelFlow {
        val primaryDeferred = async(start = CoroutineStart.UNDISPATCHED) { loadPrimary() }
        if (primaryDeferred.isCancelled) primaryDeferred.await()
        val secondaryDeferred = async { loadSecondary() }
        val primary = primaryDeferred.await()
        if (secondaryDeferred.isCompleted) {
            send(assemble(primary, secondaryDeferred.await()))
        } else {
            send(assemble(primary, null))
            val secondary = secondaryDeferred.await()
            if (secondary != null) {
                send(assemble(primary, secondary))
            }
        }
    }
} else {
    flow {
        val primary = loadPrimary()
        emit(assemble(primary, null))
        val secondary = loadSecondary()
        if (secondary != null) {
            emit(assemble(primary, secondary))
        }
    }
}

/** Non-sensitive, per-work status. Only source IDs and public states cross the plugin boundary. */
enum class PlaybackSourceState { CHECKING, READY, EXTERNAL, REGION_RESTRICTED, FAILED }

private const val SOURCE_STATE_PREFIX = "playbackSource."

fun VideoDetail.withPlaybackSources(states: Map<String, PlaybackSourceState>): VideoDetail {
    val labels = states.entries.associate { (id, state) -> SOURCE_STATE_PREFIX + id to state.name }
    return copy(item = item.copy(extra = item.extra + labels))
}

val VideoDetail.playbackSources: Map<String, PlaybackSourceState>
    get() = item.extra.mapNotNull { (key, value) ->
        if (!key.startsWith(SOURCE_STATE_PREFIX)) return@mapNotNull null
        val id = key.removePrefix(SOURCE_STATE_PREFIX)
        if (id.length !in 1..16 || !id.all(Char::isLetterOrDigit)) return@mapNotNull null
        PlaybackSourceState.entries.find { it.name == value }?.let { id to it }
    }.toMap()

interface VideoSource {
    /** Optional anonymous, fixed-address index supplied only by the installed base. */
    val publicIndex: PublicVideoIndex? get() = null
    suspend fun loadVideoDetail(url: String): VideoDetail
    /** Emit the first playable detail, then cumulative stream lists for the same item. Emit an empty list only as the final fallback. */
    fun playbackDetails(url: String): Flow<VideoDetail> = flow { emit(loadVideoDetail(url)) }

    /** Resolve this failed source only. Older and external providers may not support targeted retries. */
    suspend fun retryPlaybackSource(url: String, sourceId: String): VideoDetail? = null

    suspend fun refreshStreams(url: String): List<VideoStream> = loadVideoDetail(url).streams
    suspend fun refreshDownloadStreams(url: String): List<VideoStream> {
        val detail = loadVideoDetail(url)
        return (detail.downloadStreams + detail.streams).distinct()
    }
}

interface GallerySource {
    /** Opt-in: search declares an exact image count; unconfirmed details must not be cached. */
    val imageCounts: GalleryImageCounts? get() = null

    /** Whether online detail loading may reuse a saved gallery from a different session. */
    val allowsSharedDetailCache: Boolean get() = true

    /**
     * When greater than zero, an online detail younger than this may be reused before any network
     * call, so a challenge-protected gallery reopens without re-enumerating its pages.
     * Zero keeps the historical network-first behaviour; [Long.MAX_VALUE] keeps every viewed
     * gallery reusable forever.
     */
    val cachedDetailTtlMs: Long get() = 0L

    /**
     * When true, pages already read for this site are exempt from the shared reading-cache size and
     * age sweeps, so everything viewed stays on disk for a site whose pages are expensive to
     * rebuild. Explicit cache clearing still removes them.
     */
    val keepsReadingCacheForever: Boolean get() = false
    val originalImageSource: SiteOriginalImageSource? get() = null

    suspend fun loadGalleryDetail(url: String): GalleryDetail
    suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean = false,
    ): GalleryPage

    suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean = false,
        forceReload: Boolean = false,
    ): GalleryPage

    /**
     * Site-specific recovery URL when image download fails (e.g., E-Hentai `?nl=<token>` on 403/TLS/redirect).
     */
    fun reloadUrlOnError(cause: SiteException, page: GalleryPage): String? = null

    /**
     * When true, cross-host image redirects are treated as error/reload triggers (e.g., E-Hentai/ExHentai).
     */
    val rejectCrossHostImageRedirect: Boolean get() = false
}

interface SearchSource {
    suspend fun search(request: FeedRequest): FeedPage
    /** Kinds independently searchable via FeedRequest.mediaKind; browsing support alone is not sufficient. */
    val supportedMediaKinds: Set<MediaKind> get() = emptySet()
    val supportedScopes: Set<SearchScope> get() = setOf(SearchScope.ALL)
    val supportedFilters: Set<AdvancedFilterField> get() = emptySet()
    val supportsExcludeTags: Boolean get() = false
    fun supportsExcludeTags(scope: SearchScope): Boolean = supportsExcludeTags && scope in supportedScopes
    val isDirectorySearch: Boolean get() = false
    fun isDirectorySearch(scope: SearchScope): Boolean = isDirectorySearch
    fun supportedSearchSorts(scope: SearchScope = SearchScope.ALL): List<FeedSort> = emptyList()
    /** Opt-in fuzzy profile consumed by the layer-1 fallback rewriter; default is disabled. */
    val searchQueryProfile: SearchQueryProfile get() = SearchQueryProfile()
}

interface DirectorySource {
    /** The server exposes a single snapshot. Filtering must stay within that snapshot. */
    fun loadedOnly(section: String): Boolean = false

    /** Paged archives with no remote text filter can still search all pages already loaded. */
    fun filterLoadedPages(section: String): Boolean = false

    suspend fun loadDirectory(
        section: String,
        page: Int = 1,
        query: String? = null,
    ): List<DirectoryEntry>

    fun directorySections(): List<SiteSectionSpec> = emptyList()
}

sealed interface AuthMode {
    data object None : AuthMode
    data object FormCredentials : AuthMode
    data object JwtBearer : AuthMode
    data object AgeConfirmation : AuthMode
    data class WebViewCookie(
        val loginUrl: String,
        val targetUrl: String,
        val allowedHosts: Set<String>,
        val requiredCookies: Set<String>,
        val optionalCookies: Set<String> = emptySet(),
    ) : AuthMode

    data class CookieImport(
        val requiredCookies: Set<String>,
        val optionalCookies: Set<String> = emptySet(),
    ) : AuthMode
}

data class AuthState(
    val isAuthenticated: Boolean,
    val username: String? = null,
    val epoch: Long = 0L,
    val automaticAgeConfirmation: Boolean = false,
    val sessionExpired: Boolean = false,
) {
    @Deprecated("Binary compatibility with the pinned site DEX", level = DeprecationLevel.HIDDEN)
    constructor(
        isAuthenticated: Boolean,
        username: String? = null,
        epoch: Long = 0L,
        automaticAgeConfirmation: Boolean = false,
    ) : this(isAuthenticated, username, epoch, automaticAgeConfirmation, sessionExpired = false)
}

interface AuthProvider {
    /** Only these exact built-in HTTPS endpoints may receive a password from the host. */
    val credentialEndpoints: Set<String> get() = emptySet()
    val mode: AuthMode
    val requiresAuthGate: Boolean get() = false

    /**
     * True when this provider implements a working credential POST even though its primary
     * [mode] is WebView-based. Lets the account screen offer both paths without site-ID branching.
     */
    val supportsCredentialFallback: Boolean get() = false

    /** Multi-step logins keep token exchange in the trusted host, outside the password broker. */
    suspend fun credentialCandidate(username: String, password: String): SiteLoginResult? = null
    suspend fun exchangeCredential(candidate: SiteLoginResult): SiteLoginResult = candidate

    suspend fun loginWithCredentials(username: String, password: String): AuthState =
        throw SiteException.Unsupported("Credential login is not supported for this site")

    suspend fun importCookies(cookies: Map<String, String>): AuthState =
        throw SiteException.Unsupported("Cookie import is not supported for this site")

    /**
     * Fallback used only when the official isolated WebView already loaded the site's target page
     * and native OkHttp verification was blocked by a browser TLS/JA3 challenge. Implementations
     * MUST still verify account identity from [verifiedPageHtml] before persisting [cookies].
     */
    suspend fun importCookiesFromVerifiedPage(
        cookies: Map<String, String>,
        finalUrl: String,
        verifiedPageHtml: String,
    ): AuthState = importCookies(cookies)

    /** Called only after the user explicitly confirms the site's stated minimum age. */
    suspend fun confirmAge(): AuthState =
        throw SiteException.Unsupported("Age confirmation is not supported for this site")

    /** Called by the user's site-specific automatic confirmation toggle. */
    suspend fun setAutomaticAgeConfirmation(enabled: Boolean) {
        throw SiteException.Unsupported("Automatic age confirmation is not supported for this site")
    }

    suspend fun logout() {}

    suspend fun currentAuthState(): AuthState = AuthState(isAuthenticated = false)

    /**
     * Always-attached non-sensitive site cookies (e.g., E-Hentai/ExHentai `nw=1`).
     */
    fun defaultCookies(host: String): Map<String, String> = emptyMap()

    /**
     * Site-specific per-host request headers (e.g., Iwara `Origin`/`x-site` and `Authorization` strictly on API hosts).
     */
    fun decorateRequestHeaders(request: SiteHttpRequest, host: String): Map<String, String> = emptyMap()

    data object None : AuthProvider {
        override val mode: AuthMode = AuthMode.None
    }
}

sealed interface ResolvedLink {
    val canonicalUrl: String?

    data class Feed(val request: FeedRequest) : ResolvedLink {
        override val canonicalUrl: String? get() = null
    }
    data class Video(val siteId: SiteId, val id: String, override val canonicalUrl: String) : ResolvedLink
    data class Audio(val siteId: SiteId, val id: String, override val canonicalUrl: String) : ResolvedLink
    data class Gallery(
        val siteId: SiteId,
        val id: String,
        override val canonicalUrl: String,
        val pageIndex: Int? = null,
    ) : ResolvedLink

    data class Directory(val siteId: SiteId, val section: String, override val canonicalUrl: String) : ResolvedLink

    data class Novel(val siteId: SiteId, val id: String, override val canonicalUrl: String, val chapterId: String? = null, val chapterUrl: String? = null) : ResolvedLink
}

interface LinkResolver {
    fun canHandle(url: String): Boolean
    fun canonicalize(url: String): String?
    fun resolve(url: String): ResolvedLink?
}

data class MirrorSwitchCount(val fromHost: String, val toHost: String, val count: Long)

data class HostRouterDiagnostics(
    val candidateHosts: List<String>,
    val activeHost: String?,
    val leaseRouteKey: String? = null,
    val leaseRemainingMs: Long = 0L,
    val coolingDownHosts: Map<String, Long> = emptyMap(),
    val recentMirrorSwitches: List<MirrorSwitchCount> = emptyList(),
)

interface HostRouter {
    suspend fun activeHost(routeKey: String = "default"): String
    fun candidateHosts(): List<String>
    fun rewriteUrl(url: String, host: String): String
    fun reportHostFailure(host: String, routeKey: String = "default", cause: Throwable? = null) {}
    fun reportHostSuccess(host: String, routeKey: String = "default") {}
    fun diagnostics(): HostRouterDiagnostics = HostRouterDiagnostics(
        candidateHosts = candidateHosts(),
        activeHost = candidateHosts().firstOrNull(),
    )
    fun resetLease() {}

    class Standard(hosts: List<String>) : HostRouter {
        private val normalizedHosts: List<String> = hosts
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()

        override suspend fun activeHost(routeKey: String): String =
            normalizedHosts.firstOrNull().orEmpty()

        override fun candidateHosts(): List<String> = normalizedHosts

        override fun rewriteUrl(url: String, host: String): String =
            HostRouter.rewriteUrl(url, host)
    }

    companion object {
        fun rewriteUrl(url: String, host: String): String {
            val targetHost = host.trim().lowercase(Locale.ROOT)
            if (targetHost.isEmpty()) return url
            val uri = runCatching { URI(url) }.getOrNull() ?: return url
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: "https"
            val portPart = if (uri.port > 0 && uri.port != 443 && uri.port != 80) ":${uri.port}" else ""
            val pathPart = uri.rawPath.orEmpty()
            val queryPart = uri.rawQuery?.let { "?$it" }.orEmpty()
            val fragmentPart = uri.rawFragment?.let { "#$it" }.orEmpty()
            return "$scheme://$targetHost$portPart$pathPart$queryPart$fragmentPart"
        }
    }
}

interface SeriesSource {
    suspend fun loadChapters(seriesId: String): List<MediaItem>
}
