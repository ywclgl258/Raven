package com.raven.app.sites.comic

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.offsetFeedPage
import com.raven.app.core.sitespi.pageOffset
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeString
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * Shared protocol helpers, header builders, and JSON parsers for CopyManga (`mangacopy`)
 * and HotManga (`relamanhua`), aligned with official CopyManga 3.1.1 and Kira/Copy20 references.
 */
internal object CopyHotApiSupport {

    const val DEFAULT_COPY_APP_VERSION: String = CopyAppProtocol.DEFAULT_COPY_APP_VERSION
    const val DEFAULT_COPY_VERSION_CODE: String = CopyAppProtocol.DEFAULT_COPY_VERSION_CODE
    const val COPY_OFFICIAL_CERT_MD5: String = CopyAppProtocol.COPY_OFFICIAL_CERT_MD5
    const val HOTMANGA_WEB_VERSION: String = "2024.04.28"

    val COPY_API_HOSTS: List<String> = CopyAppProtocol.COPY_API_HOSTS

    val HOTMANGA_API_HOSTS: List<String> = listOf(
        "mapi.hotmangasg.com",
        "mapi.hotmangasd.com",
        "mapi.hotmangasf.com",
        "api.manga2026.xyz",
        "mapi.elfgjfghkk.club",
        "mapi.fgjfghkkcenter.club",
        "mapi.fgjfghkk.club",
    )

    val COPY_UM_STRING: String = CopyAppProtocol.COPY_UM_STRING

    val COVER_SIZE_REGEX = CopyAppProtocol.COVER_SIZE_REGEX

    val THEMES: List<Pair<String, String>> = listOf(
        "aiqing" to "爱情",
        "huanlexiang" to "欢乐向",
        "maoxian" to "冒险",
        "qihuan" to "奇幻",
        "baihe" to "百合",
        "xiaoyuan" to "校园",
        "kehuan" to "科幻",
        "dongfang" to "东方",
        "danmei" to "耽美",
        "gedou" to "格斗",
        "teenslove" to "TL",
        "shenghuo" to "生活",
        "qingxiaoshuo" to "轻小说",
        "qita" to "其他",
        "xuanyi" to "悬疑",
        "mengxi" to "萌系",
        "shengui" to "神鬼",
        "zhichang" to "职场",
        "zhiyu" to "治愈",
        "jiecao" to "节操",
    )

    val CATALOG_SECTIONS: List<SiteSectionSpec> = buildCopyHotCatalogSections(THEMES)

    data class ComicMetadata(
        val authors: List<AuthorRef>,
        val tags: List<TagRef>,
        val description: String,
        val statusLabel: String?,
        val popular: Long?,
        val updatedAt: String?,
        val comicUuid: String? = null,
        val regionLabel: String? = null,
        val lastChapterName: String? = null,
        val categories: List<TagRef> = emptyList(),
    )

    data class ChapterEntry(
        val uuid: String,
        val name: String,
        val groupPathWord: String = "default",
        val groupName: String = "",
        val datetimeCreated: String? = null,
        val locked: Boolean = false,
    ) {
        val displayTitle: String
            get() = if (groupPathWord == "default" || groupName.isBlank()) {
                name
            } else {
                "[$groupName] $name"
            }
    }

    private val ASCII_SLUG_REGEX = Regex("""^[a-z0-9_-]{2,40}$""")

    fun resolveThemeSlug(raw: String?): String? {
        val cleaned = raw?.trim()?.removePrefix("theme_")?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        THEMES.firstOrNull { it.first.equals(cleaned, ignoreCase = true) || it.second.equals(cleaned, ignoreCase = true) }
            ?.let { return it.first }
        val lower = cleaned.lowercase(Locale.ROOT)
        return if (ASCII_SLUG_REGEX.matches(lower)) lower else null
    }

    fun md5Hex(input: String): String = CopyAppProtocol.md5Hex(input)

    fun hmacSha256Hex(key: String, message: String): String = CopyAppProtocol.hmacSha256Hex(key, message)

    fun utc8Date(epochMillis: Long): String = CopyAppProtocol.utc8Date(epochMillis)

    fun stableDeviceIdentity(sessionStore: SiteSessionStore?, siteId: SiteId): Pair<String, String> =
        CopyAppProtocol.stableDeviceIdentity(sessionStore, siteId)

    fun buildCopyAppHeaders(
        version: String = DEFAULT_COPY_APP_VERSION,
        versionCode: String = DEFAULT_COPY_VERSION_CODE,
        device: String,
        pseudoId: String,
        token: String? = null,
        epochMillis: Long = System.currentTimeMillis(),
    ): Map<String, String> = CopyAppProtocol.buildCopyAppHeaders(
        version = version,
        versionCode = versionCode,
        device = device,
        pseudoId = pseudoId,
        token = token,
        epochMillis = epochMillis,
    )

    fun isPinnedApiHost(host: String, pinnedHosts: List<String>): Boolean =
        CopyAppProtocol.isPinnedApiHost(host, pinnedHosts)

    fun accountHeaders(
        store: SiteSessionStore?,
        siteId: SiteId,
        expectedEpoch: Long?,
        isPinnedHost: Boolean,
        switchedMessage: String,
    ): Map<String, String> = CopyAppProtocol.accountHeaders(
        store = store,
        siteId = siteId,
        expectedEpoch = expectedEpoch,
        isPinnedHost = isPinnedHost,
        switchedMessage = switchedMessage,
    )

    fun buildHotmangaHeaders(token: String? = null): Map<String, String> = buildMap {
        put("Accept", "application/json")
        put("platform", "3")
        put("User-Agent", SiteNetworkProfile.DEFAULT_MOBILE_UA)
        put("webp", "1")
        put("version", HOTMANGA_WEB_VERSION)
        put("X-Requested-With", "com.manga2020.app")
        if (!token.isNullOrBlank()) {
            put("Authorization", "Token $token")
        }
    }

    fun encodeLoginPassword(password: String, salt: Int): String =
        CopyAppProtocol.encodeLoginPassword(password, salt)

    fun stripCoverSize(cover: String): String = CopyAppProtocol.stripCoverSize(cover)

    fun isIpOrClientBlocked210(code: Int, message: String): Boolean =
        CopyAppProtocol.isIpOrClientBlocked210(code, message)

    fun parseComicSummary(
        rawObj: JsonObject,
        siteId: SiteId,
        baseUrl: String,
        comicWebPathPrefix: String = "/comic",
    ): MediaItem? = CopyHotParsers.parseComicSummary(rawObj, siteId, baseUrl, comicWebPathPrefix)

    fun parseComicMetadata(comic: JsonObject): ComicMetadata = CopyHotParsers.parseComicMetadata(comic)

    /**
     * Extracts chapter image URLs and restores real page order when the API provides
     * a valid `words` index permutation (used by CopyManga `/chapter2/`).
     */
    fun orderChapterImages(chapterObj: JsonObject): List<String> = CopyHotParsers.orderChapterImages(chapterObj)

    fun parseApiErrorOrNull(
        code: Int,
        message: String,
        siteId: SiteId,
    ): SiteException? = CopyAppProtocol.parseApiErrorOrNull(code, message, siteId)
}

/**
 * Shared CopyManga / HotManga search pipeline.
 *
 * - AUTHOR: 先探测 `search/comic?q_type=author` 拿作者真实 slug（列表页的 author.path_word 常是
 *   显示名本身，`comics?author=<显示名>` 必然 0 条）；无精确同名作者时退回分页的作者向检索，
 *   绝不把原始显示名当过滤器。
 * - TAG: 命中题材目录时路由到 `comics?theme=<slug>`；第 1 页 0 条（ASCII 猜测 slug 无真实题材）
 *   时退回全文检索并记住偏好，保证分页一致。
 * - stopOnEmpty 让真实空页不再继续翻页。
 */
internal class CopyHotSearchFlow(
    private val pageSize: Int,
    private val api: suspend (String, List<Pair<String, String>>) -> JsonObject,
    private val feed: CopyFeedRequest,
) {
    private val authorSlugCache = LruCache<String, String>(CACHE_ENTRIES, CACHE_TTL_MS)
    private val tagTextFallback = LruCache<String, Boolean>(CACHE_ENTRIES, CACHE_TTL_MS)

    suspend fun search(
        query: String,
        page: Int,
        scope: SearchScope,
        sort: FeedSort = FeedSort.DEFAULT,
    ): FeedPage {
        val offset = pageOffset(page, pageSize)
        val ordering = if (sort == FeedSort.NEWEST) "-datetime_updated" else "-popular"
        val results = when (scope) {
            SearchScope.AUTHOR -> searchAuthor(query, offset, ordering)
            SearchScope.TAG -> searchTag(query, page, offset, ordering)
            else -> feed("search/comic", textParams(query, offset))
        }
        return offsetFeedPage(results.items, page, results.offset?.toLong() ?: offset, results.total ?: 0, query, stopOnEmpty = true)
    }

    private suspend fun searchAuthor(query: String, offset: Long, ordering: String): CopyFeedRows {
        resolveAuthorSlug(query)?.let { slug ->
            return feed("comics", filterParams("author", slug, ordering, offset))
        }
        return feed("search/comic", textParams(query, offset, qType = "author"))
    }

    private suspend fun searchTag(query: String, page: Int, offset: Long, ordering: String): CopyFeedRows {
        if (tagTextFallback.get(query) != true) {
            CopyHotApiSupport.resolveThemeSlug(query)?.let { theme ->
                val themed = feed("comics", filterParams("theme", theme, ordering, offset))
                if (page > 1 || themed.items.isNotEmpty()) return themed
                tagTextFallback.put(query, true)
            }
        }
        return feed("search/comic", textParams(query, offset))
    }

    /**
     * 按作者筛选只认 slug；这里先按名字检索一次，从命中条目里取出该作者的真实 slug
     * （能取到就缓存，后续分页不再重复检索）。
     */
    private suspend fun resolveAuthorSlug(query: String): String? {
        authorSlugCache.get(query)?.let { return it }
        val results: JsonObject = try {
            api("search/comic", textParams(query, 0L, qType = "author", limit = AUTHOR_PROBE_LIMIT))
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            // 探测失败时退回作者向检索（可排查），不把原始显示名当过滤器。
            RavenLog.w("CopyHotSearch", "作者 slug 解析失败：${error.javaClass.simpleName}")
            return null
        }
        val slug = results.safeArray("list").orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(CopyHotParsers::comicObject) }
            .firstNotNullOfOrNull { comic -> matchedAuthorSlug(comic, query) }
            ?: return null
        authorSlugCache.put(query, slug)
        return slug
    }

    /** 同一份检索结果会带出名字相近的其它作者，必须按名字精确命中才认这个 slug。 */
    private fun matchedAuthorSlug(comic: JsonObject, query: String): String? =
        comic.safeArray("author").orEmpty().firstNotNullOfOrNull { element ->
            val author = element as? JsonObject ?: return@firstNotNullOfOrNull null
            if (!author.safeString("name").trim().equals(query.trim(), ignoreCase = true)) {
                return@firstNotNullOfOrNull null
            }
            author.safeString("path_word").takeIf(String::isNotBlank)
        }

    private fun nativeParams(key: String, value: String, ordering: String, limit: Int, offset: Long) =
        RustParsers.request(382, {
            text(key)
            text(value)
            text(ordering)
            int(limit)
            long(offset)
        }) { copyCatalogParams() }

    private fun filterParams(key: String, value: String, ordering: String, offset: Long) =
        nativeParams(key, value, ordering, pageSize, offset) ?: listOf(
            "free_type" to "1",
            "ordering" to ordering,
            key to value,
            "limit" to pageSize.toString(),
            "offset" to offset.toString(),
            "platform" to "3",
        )

    private fun textParams(query: String, offset: Long, qType: String = "", limit: Int = pageSize) =
        nativeParams(if (qType == "author") "q_author" else "q", query, "", limit, offset) ?: listOf(
            "platform" to "3",
            "q" to query,
            "q_type" to qType,
            "free_type" to "1",
            "limit" to limit.toString(),
            "offset" to offset.toString(),
        )

    private companion object {
        private const val AUTHOR_PROBE_LIMIT = 5
        private const val CACHE_ENTRIES = 64
        private const val CACHE_TTL_MS = 60 * 60 * 1_000L
    }
}
