package com.raven.app.sites.audio

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.AccountFolder
import com.raven.app.core.sitespi.AccountFolderPage
import com.raven.app.core.sitespi.AccountFolders
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.accountJson
import com.raven.app.core.sitespi.readAccount
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.withAccountLists
import java.util.UUID
import kotlin.random.Random
import kotlinx.serialization.json.JsonObject

/**
 * ASMR Online（`www.asmr-100.com` / `asmr.one`）— 同人音声聚合站。
 *
 * 全部数据来自 Kikoeru 公开 REST API（`api.asmr-200.com`，故障自动切 `api.asmr-300.com` / `api.asmr.one`）：
 * - 目录列表：`GET /api/works?order=...&sort=...&page=N&pageSize=24[&subtitle=1][&seed=...]`
 * - 热门作品：`POST /api/recommender/popular`（免登录，支持 `keyword` DSL 与 `subtitle=1`）
 * - 推荐作品：`POST /api/recommender/recommend-for-user`（免登录匿名 `recommenderUuid` 可用，登录 `/api/auth/me` 后同步账号偏好）
 * - 检索与高级筛选：`POST /api/search/`（支持 `$tag:`、`$-tag:`、`$va:`、`$circle:`、`$lang:`、`$age:`、`$rate:`、`$duration:`、`$-duration:` 与 `subtitle=1`）
 * - 索引目录：`GET /api/tags/`、`GET /api/vas/`、`GET /api/circles/`
 * - 作品详情与音轨树：`GET /api/work/{numericId}`、`GET /api/tracks/{numericId}?v=2`
 *
 * 音声作品复用 [VideoSource] 承载：流 URL 为直连音频，播放层按 `MediaKind.AUDIO` 自动路由至音声播放页。
 */
class Asmr100SitePlugin @JvmOverloads constructor(
    internal val http: HttpClientAdapter,
    private val sessionStore: SiteSessionStore = InMemorySiteSessionStore(),
    internal val rateLimitBackoffMs: Long = 1_000L,
    internal val randomSeedProvider: () -> Int = { Random.nextInt(1, 999_999) },
    private val recommenderUuidProvider: () -> String = { UUID.randomUUID().toString() },
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    internal val asmrAuthProvider = Asmr100AuthProvider(
        http = http,
        sessionStore = sessionStore,
        rateLimitBackoffMs = rateLimitBackoffMs,
        recommenderUuidProvider = recommenderUuidProvider,
    )

    override val authProvider: AuthProvider = asmrAuthProvider

    /** `workId (RJ/BJ/VJ...) -> numeric API id` cache populated from feeds/search to avoid extra round-trips. */
    internal val workNumericIdCache = LruCache<String, Int>(
        maxEntries = 512,
        ttlMs = WORK_ID_CACHE_TTL_MS,
    )

    /** Caches full `/api/tags/`, `/api/vas/`, `/api/circles/` directory lists for responsive local paging & search. */
    internal val directoryCache = LruCache<String, List<DirectoryEntry>>(
        maxEntries = 8,
        ttlMs = DIRECTORY_CACHE_TTL_MS,
    )

    /** Remembers untyped `SearchScope.AUTHOR` queries that resolved via `$circle:` fallback for page 2+. */
    internal val authorCircleFallbackCache = LruCache<FeedRequest, Boolean>(
        maxEntries = 128,
        ttlMs = DIRECTORY_CACHE_TTL_MS,
    )

    @Volatile
    internal var preferredApiBase: String = API_BASE

    internal fun orderedApiBases(): List<String> {
        val current = preferredApiBase
        if (current == API_BASE || current !in API_BASE_CANDIDATES) return API_BASE_CANDIDATES
        return listOf(current) + API_BASE_CANDIDATES.filterNot { it == current }
    }

    override val feedSource: FeedSource = asmrFeedSource(this).withAccountLists(descriptor, ::accountPage)

    private suspend fun accountPage(section: SiteSectionSpec, request: FeedRequest): FeedPage =
        sessionStore.readAccount(id) { epoch ->
            val filter = section.id.removePrefix("progress-")
            require(filter in listeningStates)
            val path = "/api/review?order=updated_at&sort=desc&page=${request.page}&filter=$filter"
            parseFeedResponse(accountData(path, epoch), request, request.page, null, false, personal = true)
        }

    override val accountWriter = listeningWriter(http, sessionStore)
    override val accountFolders = AccountFolders(id, sessionStore, "我的听单", MediaKind.AUDIO, ::playlists, ::playlistWorks)

    private suspend fun accountData(path: String, epoch: Long): JsonObject {
        val token = sessionStore.getBearerToken(id)?.takeIf(String::isNotBlank)
            ?: throw SiteException.AuthRequired(siteId = id)
        val urls = API_BASE_CANDIDATES.map { it + path }
        return sessionStore.accountJson(http, id, epoch, urls, mapOf("Authorization" to "Bearer $token"))
    }

    private suspend fun playlists(page: Int, epoch: Long): AccountFolderPage {
        val data = accountData("/api/playlist/get-playlists?page=$page&pageSize=12&filterBy=owned", epoch)
        val rows = data.safeArray("playlists") ?: throw SiteException.ParseError("未能读取我的听单", id)
        val folders = rows.map { row ->
            val entry = row as? JsonObject ?: throw SiteException.ParseError("听单格式异常", id)
            AccountFolder(entry.safeString("id"), entry.safeString("name"))
        }
        return AccountFolderPage(folders, page, data.hasNextAccountPage(page, folders.size))
    }

    private suspend fun playlistWorks(folder: String, request: FeedRequest, epoch: Long): FeedPage {
        val key = HtmlUrlCleaner.encodeQueryParam(folder)
        val data = accountData("/api/playlist/get-playlist-works?id=$key&page=${request.page}&pageSize=12", epoch)
        return parseFeedResponse(data, request, request.page, null, false, personal = true)
    }

    override val searchSource: SearchSource = asmrSearchSource(this)

    override val directorySource: DirectorySource = asmrDirectorySource(this)

    override val videoSource: VideoSource = asmrVideoSource(this)

    override val linkResolver: LinkResolver = asmrLinkResolver(this)

    // ---- statics (backward-compatible API surface) ----

    companion object {
        val SITE_ID: SiteId = Asmr100QueryBuilder.SITE_ID
        const val BASE_URL: String = Asmr100QueryBuilder.BASE_URL
        const val API_BASE: String = Asmr100QueryBuilder.API_BASE
        val API_BASE_CANDIDATES: List<String> = Asmr100QueryBuilder.API_BASE_CANDIDATES
        const val EXTRA_API_ID: String = Asmr100Parsers.EXTRA_API_ID
        const val PAGE_SIZE: Int = Asmr100QueryBuilder.PAGE_SIZE
        val DESCRIPTOR: SiteDescriptor = Asmr100QueryBuilder.DESCRIPTOR

        private const val WORK_ID_CACHE_TTL_MS: Long = 30 * 60 * 1_000L
        private const val DIRECTORY_CACHE_TTL_MS: Long = 10 * 60 * 1_000L

        fun orderSortFor(sort: FeedSort): Pair<String, String> =
            Asmr100QueryBuilder.orderSortFor(sort)

        fun resolveFeedUrl(request: FeedRequest, apiBase: String = API_BASE): String =
            Asmr100QueryBuilder.resolveFeedUrl(request, apiBase)

        fun searchRequestBody(keyword: String, page: Int, order: String, sort: String): JsonObject =
            Asmr100QueryBuilder.searchRequestBody(keyword = keyword, page = page, order = order, sort = sort)

        fun extractWorkId(raw: String): String? =
            Asmr100Parsers.extractWorkId(raw)

        fun flattenAudioTracks(rootNodes: List<JsonObject>): List<VideoStream> =
            Asmr100Parsers.flattenAudioTracks(rootNodes)

        fun audioMimeHint(extension: String): String? =
            Asmr100Parsers.audioMimeHint(extension)

        fun feedTitle(request: FeedRequest): String =
            Asmr100QueryBuilder.feedTitle(request)

        fun looksLikeJson(text: String): Boolean =
            Asmr100Parsers.looksLikeJson(text)
    }
}
