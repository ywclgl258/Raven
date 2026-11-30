package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedFilterField
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * 拷贝漫画 (`SiteId.MANGACOPY`) 连载漫画插件。
 *
 * 深度参考官方 Android 3.1.1 客户端、caolib/kira 与 copymanga-copy20 抗限流架构：
 * 1. 官方 App 签名通道：携带 `COPY/<version>`、`versioncode`、`platform=3`、`device`、`pseudoid`、
 *    `umstring`、`dt` 与 `X-Auth-Timestamp` / `X-Auth-Signature`（HMAC-SHA256），
 *    并通过 `/api/v3/system/network2` 与 `/api/v3/system/appVersion/last` 懒刷新动态线路与版本；
 * 2. 多节点健康路由：`MirrorLeaseRouter` 管理拷贝 API 节点与热辣兜底节点；
 * 3. 三级防风控兜底链（对抗第三方 210 限制与单点限流）：
 *    - 详情/章节：拷贝签名 API（多节点重试） -> 热辣同源 API 集群；
 *    - 章节图页：拷贝 `/chapter2/`（按 `words` 重排）-> 拷贝 `/chapter/` -> 热辣 `/chapter/` -> 桌面 HTML AES-CBC；
 * 4. 内存 LRU+TTL 缓存详情、章节目录与图页列表，减少重复请求触发风控。
 */
class MangacopySitePlugin(
    httpClient: HttpClientAdapter,
    sessionStore: SiteSessionStore? = null,
    clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    override val descriptor: SiteDescriptor = DESCRIPTOR

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val apiTransport = CopyApiTransport(httpClient, sessionStore, json, descriptor.displayName)
    private val copyApp = CopyAppApiStrategy(httpClient, sessionStore, json, clockMs, descriptor.displayName, apiTransport)
    private val hotFallback = CopyHotFallbackStrategy(httpClient, apiTransport, clockMs)
    private val desktopHtml = CopyDesktopHtmlStrategy(httpClient, json)
    private val catalog = CopyCatalogSource(descriptor, clockMs, ::apiCopyOrHot)

    private val chapterImageCache = LruCache<String, List<String>>(
        maxEntries = 128,
        ttlMs = CHAPTER_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override val hostRouter: HostRouter = copyApp.hostRouter
    override val authProvider: AuthProvider = copyApp
    override val feedSource: FeedSource = catalog
    override val seriesSource: SeriesSource = catalog
    override val searchSource: SearchSource = catalog

    override val gallerySource: GallerySource = object : GallerySource {
        override suspend fun loadGalleryDetail(url: String): GalleryDetail {
            val pathWord = extractPathWord(url)
                ?: throw SiteException.ParseError("无法识别拷贝漫画地址：$url", siteId = SiteId.MANGACOPY)
            val results = catalog.fetchComicDetailResults(pathWord)
            val comic = results.safeObject("comic")
                ?: throw SiteException.ParseError("拷贝漫画详情数据为空", siteId = SiteId.MANGACOPY)
            val name = comic.safeString("name").ifBlank { "Comic $pathWord" }
            val cover = CopyHotApiSupport.stripCoverSize(comic.safeString("cover"))
            val metadata = CopyHotApiSupport.parseComicMetadata(comic)
            val groupsObj = results.safeObject("groups")
            val directChapterUuid = parseChapterUuid(url)

            val chaptersResult = try {
                Result.success(catalog.loadChapters(pathWord, groupsObj, throwIfAllFailed = true))
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                if (directChapterUuid == null) throw error
                Result.failure(error)
            }
            val chapters = chaptersResult.getOrDefault(emptyList())
            val target = if (directChapterUuid != null) {
                chapters.firstOrNull { it.uuid == directChapterUuid }
                    ?: CopyHotApiSupport.ChapterEntry(directChapterUuid, "章节 $directChapterUuid")
            } else {
                chapters.firstOrNull()
            }
            val chapterWebUrl = target?.let { "${descriptor.baseUrl}/comic/$pathWord/chapter/${it.uuid}" }
            val pages = if (target != null) {
                loadChapterImages(pathWord, target.uuid, forceReload = false).mapIndexed { index, imageUrl ->
                    GalleryPage(index = index + 1, pageUrl = "$chapterWebUrl#${index + 1}", imageUrl = imageUrl)
                }
            } else {
                emptyList()
            }
            val itemId = if (directChapterUuid != null) "$pathWord:$directChapterUuid" else pathWord
            val itemUrl = if (directChapterUuid != null) {
                chapterWebUrl ?: "${descriptor.baseUrl}/comic/$pathWord"
            } else {
                "${descriptor.baseUrl}/comic/$pathWord"
            }
            val hasMultipleChapters = chapters.size > 1 || (directChapterUuid != null && chaptersResult.isFailure)
            val comments = if (directChapterUuid == null && !metadata.comicUuid.isNullOrBlank()) {
                catalog.fetchComments(metadata.comicUuid)
            } else {
                emptyList()
            }
            return GalleryDetail(
                item = MediaItem(
                    siteId = SiteId.MANGACOPY,
                    id = itemId,
                    url = itemUrl,
                    kind = MediaKind.SERIAL_COMIC,
                    title = if (directChapterUuid != null) "$name · ${target?.displayTitle.orEmpty()}" else name,
                    coverUrl = cover,
                    pageCount = pages.size,
                    views = metadata.popular,
                    dateLabel = metadata.updatedAt,
                    author = metadata.authors.firstOrNull(),
                    tags = metadata.tags,
                    extra = buildMap {
                        put("comicId", pathWord)
                        put("chapterUuid", target?.uuid.orEmpty())
                        put("chapterName", target?.displayTitle.orEmpty())
                        metadata.statusLabel?.let { put("status", it) }
                        metadata.regionLabel?.let { put("region", it) }
                        metadata.lastChapterName?.let { put("lastChapter", it) }
                    },
                ),
                description = metadata.description,
                pageCount = pages.size.coerceAtLeast(1),
                pages = pages,
                tags = metadata.tags,
                authors = metadata.authors,
                categories = metadata.categories,
                comments = comments,
                chaptersUrl = if (hasMultipleChapters) "${descriptor.baseUrl}/comic/$pathWord#chapters" else null,
            )
        }

        override suspend fun loadGalleryPage(
            detail: GalleryDetail,
            pageIndex: Int,
            forceReload: Boolean,
        ): GalleryPage {
            if (pageIndex !in 1..detail.pageCount) {
                throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.MANGACOPY)
            }
            if (!forceReload) {
                detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
            }
            val uuid = detail.item.extra["chapterUuid"].orEmpty().ifBlank {
                // 阅读器可能从数据库/路由重建详情而丢失 extra，此时从 pageUrl 反推章节 uuid。
                detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
                    ?.let { ComicUrl.parse(it)?.pathSegments?.lastOrNull() }
                    .orEmpty()
            }
            if (uuid.isBlank()) {
                throw SiteException.ParseError("拷贝漫画章节信息缺失", siteId = SiteId.MANGACOPY)
            }
            val pathWord = detail.item.extra["comicId"].orEmpty()
                .ifBlank { extractPathWord(detail.item.url).orEmpty() }
                .ifBlank { detail.item.id.substringBefore(':') }
            val images = loadChapterImages(pathWord, uuid, forceReload = forceReload)
            val canonicalChapterUrl = "${descriptor.baseUrl}/comic/$pathWord/chapter/$uuid"
            return images.getOrNull(pageIndex - 1)?.let { imageUrl ->
                GalleryPage(index = pageIndex, pageUrl = "$canonicalChapterUrl#$pageIndex", imageUrl = imageUrl)
            } ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.MANGACOPY)
        }

        override suspend fun resolvePageImage(
            pageUrl: String,
            preferOriginal: Boolean,
            forceReload: Boolean,
        ): GalleryPage {
            val parsed = ComicUrl.parse(pageUrl)
                ?: throw SiteException.ParseError("无法识别拷贝漫画图页地址", siteId = SiteId.MANGACOPY)
            val pathWord = extractPathWord(pageUrl)
                ?: throw SiteException.ParseError("无法识别拷贝漫画作品编号", siteId = SiteId.MANGACOPY)
            val uuid = parseChapterUuid(pageUrl)
                ?: throw SiteException.ParseError("无法识别拷贝漫画章节编号", siteId = SiteId.MANGACOPY)
            val pageIndex = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: 1
            val images = loadChapterImages(pathWord, uuid, forceReload = forceReload)
            val canonicalChapterUrl = "${descriptor.baseUrl}/comic/$pathWord/chapter/$uuid"
            return images.getOrNull(pageIndex - 1)?.let { imageUrl ->
                GalleryPage(index = pageIndex, pageUrl = "$canonicalChapterUrl#$pageIndex", imageUrl = imageUrl)
            } ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.MANGACOPY)
        }
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean {
            val parsed = ComicUrl.parse(url) ?: return false
            return descriptor.matchesHost(parsed.host)
        }

        override fun canonicalize(url: String): String? {
            val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
            val id = extractPathWord(parsed.toString()) ?: return null
            val uuid = parseChapterUuid(parsed.toString())
            val base = "${descriptor.baseUrl}/comic/$id"
            return when {
                parsed.fragment.equals("chapters", ignoreCase = true) -> "$base#chapters"
                uuid != null -> "$base/chapter/$uuid"
                else -> base
            }
        }

        override fun resolve(url: String): ResolvedLink? {
            val parsed = ComicUrl.parse(url)?.takeIf { descriptor.matchesHost(it.host) } ?: return null
            val id = extractPathWord(parsed.toString()) ?: return null
            if (parsed.fragment.equals("chapters", ignoreCase = true)) {
                return ResolvedLink.Feed(
                    FeedRequest(
                        siteId = SiteId.MANGACOPY,
                        section = "chapters",
                        category = id,
                    ),
                )
            }
            val uuid = parseChapterUuid(parsed.toString())
            val canonical = if (uuid != null) "${descriptor.baseUrl}/comic/$id/chapter/$uuid" else "${descriptor.baseUrl}/comic/$id"
            val itemId = if (uuid != null) "$id:$uuid" else id
            return ResolvedLink.Gallery(SiteId.MANGACOPY, itemId, canonical)
        }
    }

    /**
     * 三级图页加载链：
     * 1) 拷贝签名 API `/chapter2/{uuid}`（按 `words` 重排）-> `/chapter/{uuid}`
     * 2) 热辣同源集群 `/chapter/{uuid}`（抗 210 限制）
     * 3) 桌面网页 `/comic/{pathWord}/chapter/{uuid}` AES-CBC 解密兜底
     */
    private suspend fun loadChapterImages(
        pathWord: String,
        uuid: String,
        forceReload: Boolean,
    ): List<String> {
        if (uuid.isBlank()) return emptyList()
        val cacheKey = "$pathWord:$uuid"
        if (!forceReload) {
            chapterImageCache.get(cacheKey)?.let { return it }
        }

        // Tier 1: CopyManga App signed API (/chapter2/ then /chapter/)
        var lastError: Throwable? = null
        for (suffix in listOf("chapter2", "chapter")) {
            val apiResult = try {
                val results = copyApp.request(
                    path = "comic/$pathWord/$suffix/$uuid",
                    query = listOf("platform" to "3"),
                    allowDynamicRefresh = false,
                )
                val chapterObj = results.safeObject("chapter") ?: results
                CopyHotApiSupport.orderChapterImages(chapterObj)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                lastError = error
                emptyList()
            }
            if (apiResult.isNotEmpty()) {
                chapterImageCache.put(cacheKey, apiResult)
                return apiResult
            }
        }

        // Tier 2: HotManga cluster fallback
        val hotResult = try {
            val results = hotFallback.request(
                path = "comic/$pathWord/chapter/$uuid",
                query = listOf("platform" to "3"),
            )
            val chapterObj = results.safeObject("chapter") ?: results
            CopyHotApiSupport.orderChapterImages(chapterObj)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (lastError == null) lastError = error
            emptyList()
        }
        if (hotResult.isNotEmpty()) {
            chapterImageCache.put(cacheKey, hotResult)
            return hotResult
        }

        // Tier 3: Desktop HTML AES-CBC fallback
        val htmlImages = try {
            desktopHtml.loadChapterImages(pathWord, uuid)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            throw (error as? SiteException ?: (lastError ?: error))
        }
        if (htmlImages.isNotEmpty()) {
            chapterImageCache.put(cacheKey, htmlImages)
        }
        return htmlImages
    }

    private suspend fun apiCopyOrHot(
        path: String,
        query: List<Pair<String, String>>,
    ): JsonObject {
        val copyError = try {
            return copyApp.request(path, query, allowDynamicRefresh = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            error
        }

        val shouldFallbackToHot = copyError is SiteException.Forbidden ||
            copyError is SiteException.RateLimited ||
            copyError is SiteException.Network ||
            copyError is SiteException.TlsError ||
            copyError is SiteException.NotFound
        if (!shouldFallbackToHot) throw copyError

        return try {
            hotFallback.request(path, query)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            throw copyError
        }
    }

    private fun extractPathWord(url: String): String? {
        val parsed = ComicUrl.parse(url) ?: return null
        val segments = parsed.pathSegments
        val comicIdx = segments.indexOf("comic")
        if (comicIdx >= 0 && comicIdx + 1 < segments.size) {
            return segments[comicIdx + 1].takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun parseChapterUuid(url: String): String? {
        val parsed = ComicUrl.parse(url) ?: return null
        val segments = parsed.pathSegments
        val idx = segments.indexOf("chapter")
        return segments.getOrNull(idx + 1)?.takeIf { idx >= 0 && it.isNotBlank() }
    }

    companion object {
        val SITE_ID: SiteId = SiteId.MANGACOPY
        const val BASE_URL: String = "https://www.mangacopy.com"
        const val API_BASE: String = "https://api.copy202601.com/api/v3"

        private const val CHAPTER_CACHE_TTL_MS = 30 * 60 * 1_000L

        val DESCRIPTOR: SiteDescriptor = SiteDescriptor(
            id = SITE_ID,
            displayName = "拷贝漫画",
            shortName = "拷贝",
            primaryKind = MediaKind.SERIAL_COMIC,
            supportedKinds = setOf(MediaKind.SERIAL_COMIC),
            defaultHost = "www.mangacopy.com",
            mirrorHosts = listOf(
                "copymanga.com", "www.copymanga.com", "www.copy4000.com",
                "copy4000.com", "www.copy5000.com", "copy5000.com",
                "www.copy3000.com", "copy3000.com", "copy20.com", "2025copy.com", "copymanga.fun",
            ),
            accessNote = "已启用官方 3.1.1 签名通道与多节点防限流兜底；支持可选账号登录",
            capabilities = setOf(
                SiteCapability.FEED,
                SiteCapability.EXPLORE,
                SiteCapability.SEARCH,
                SiteCapability.TAGS,
                SiteCapability.AUTHORS,
                SiteCapability.COMMENTS,
                SiteCapability.AUTH,
                SiteCapability.MIRRORS,
                SiteCapability.LISTING_TAGS,
            ),
            feedSorts = listOf(FeedSort.NEWEST, FeedSort.POPULAR),
            sections = buildList {
                add(SiteSectionSpec("latest", "最近更新", defaultSort = FeedSort.NEWEST))
                add(SiteSectionSpec("popular", "人气", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec("recs", "推荐", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec("finish", "已完结", defaultSort = FeedSort.NEWEST))
                add(SiteSectionSpec("rank_day", "日榜", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec("rank_week", "周榜", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec("rank_month", "月榜", defaultSort = FeedSort.POPULAR))
                add(SiteSectionSpec("rank_total", "总榜", defaultSort = FeedSort.POPULAR))
                CopyHotApiSupport.THEMES.forEach { (slug, title) ->
                    add(SiteSectionSpec("theme_$slug", title, category = "theme_$slug"))
                }
            },
            searchScopes = listOf(SearchScope.ALL, SearchScope.TAG, SearchScope.AUTHOR),
            supportedFilters = setOf(AdvancedFilterField.CATEGORY),
            networkProfile = SiteNetworkProfile(
                userAgent = SiteNetworkProfile.DEFAULT_MOBILE_UA,
                referer = "$BASE_URL/",
                mediaReferer = "$BASE_URL/",
                apiBase = API_BASE,
                apiHosts = (CopyHotApiSupport.COPY_API_HOSTS + CopyHotApiSupport.HOTMANGA_API_HOSTS).toSet(),
                mediaDomains = setOf(
                    "mangafunb.fun",
                    "mangafuna.xyz",
                    "mangafunc.fun",
                    "copy4000.com",
                    "copy5000.com",
                    "copy3000.com",
                    "2026copy.com",
                ),
                pageIntervalMs = 800L,
                imageIntervalMs = 150L,
            ),
        )
    }
}
