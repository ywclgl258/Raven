package com.raven.app.sites.novel

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.ReaderMenuLayout
import com.raven.app.core.model.ReaderSideRow
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.CopyCommentFeed
import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.WorkFeatures
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.withAccountLists
import java.net.URI
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * 拷贝轻小说 (`SiteId.COPYNOVEL`) 插件。
 * 复用拷贝官方 3.1.1 签名协议并与 `SiteId.MANGACOPY` 共享账号凭证桶；
 * 轻小说分卷懒加载、TXT 编码解码与 CDN 隔离设计参考 `caolib/kira`。
 */
class CopynovelSitePlugin @JvmOverloads constructor(
    httpClient: HttpClientAdapter,
    private val sessionStore: SiteSessionStore? = null,
    clockMs: () -> Long = System::currentTimeMillis,
) : SitePlugin {

    override val descriptor: SiteDescriptor = CopynovelDescriptor.descriptor

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val api = CopynovelApiClient(httpClient, sessionStore, json, clockMs)
    private val catalog = CopynovelCatalogSource(api, clockMs)

    private val volumeDetailCache = LruCache<String, CopynovelModels.CopyVolumeDetail>(
        maxEntries = 64,
        ttlMs = VOLUME_CACHE_TTL_MS,
        clockMs = clockMs,
    )
    private val volumeTextCache = LruCache<String, List<String>>(
        maxEntries = 16,
        ttlMs = TEXT_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    override val hostRouter: HostRouter = api.hostRouter
    override val accountWriter = api.accountWriter
    override val authProvider: AuthProvider = api
    override val feedSource: FeedSource = catalog.withAccountLists(descriptor, api::accountPage)
    override val searchSource: SearchSource = catalog
    override val directorySource: DirectorySource = catalog

    private val bookIds = LruCache<String, String>(maxEntries = 64, ttlMs = VOLUME_CACHE_TTL_MS, clockMs = clockMs)

    private suspend fun bookDetails(pathWord: String): JsonObject {
        val result = api.request("book/$pathWord", api.detailQueryParams())
        val uuid = (result.safeObject("book") ?: result).safeString("uuid")
        if (uuid.isNotBlank()) bookIds.put(pathWord, uuid)
        return result
    }

    override suspend fun workFeatures() = WorkFeatures(
        layout = WorkLayout(
            menu = ReaderMenuLayout(sideRow = ReaderSideRow.PROGRESS),
            discussion = CopyCommentFeed.discussionLayout,
        ),
        comments = commentSource,
        interactions = api.interactions { url, parent, offset -> comments(url, offset, parent) },
    )

    override val commentSource = WorkCommentSource { url, offset -> comments(url, offset) }

    private suspend fun comments(url: String, offset: Int, parent: String? = null): WorkCommentPage {
        val target = parseTarget(url)
            ?: throw SiteException.ParseError("无法识别小说地址", siteId = id)
        val bookUuid = bookIds.getOrPutSuspend(target.pathWord) {
            val result = bookDetails(target.pathWord)
            (result.safeObject("book") ?: result).safeString("uuid")
        }
        return CopyCommentFeed.BOOK.load(id, bookUuid, offset, parent) { path, query ->
            api.request(path, query)
        }
    }

    override val novelSource: NovelSource = object : NovelSource {
        override val requiresHostChapterDecoder = true
        override suspend fun loadNovelDetail(url: String): NovelDetail = coroutineScope {
            val target = parseTarget(url)
                ?: throw SiteException.ParseError("无法解析拷贝轻小说地址：$url", siteId = SiteId.COPYNOVEL)
            val detailDeferred = async { bookDetails(target.pathWord) }
            val volumesDeferred = async { api.request("book/${target.pathWord}/volumes") }
            CopynovelParsers.parseNovelDetail(target.pathWord, detailDeferred.await(), volumesDeferred.await())
        }

        override suspend fun loadVolumeChapters(volumeUrl: String): List<NovelChapterRef> {
            val target = parseTarget(volumeUrl)
                ?: throw SiteException.ParseError("无法解析拷贝轻小说分卷地址：$volumeUrl", siteId = SiteId.COPYNOVEL)
            val volumeId = target.volumeId
                ?: throw SiteException.ParseError("分卷地址缺少卷编号：$volumeUrl", siteId = SiteId.COPYNOVEL)
            val detail = fetchVolumeDetail(target.pathWord, volumeId)
            ensureVolumeAccessible(detail)
            return CopynovelModels.buildVolumeChapters(target.pathWord, detail.volume)
        }

        override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent {
            val target = parseTarget(chapterUrl)
                ?: throw SiteException.ParseError("无法解析拷贝轻小说章节地址：$chapterUrl", siteId = SiteId.COPYNOVEL)
            val volumeId = target.volumeId
                ?: throw SiteException.ParseError("章节地址缺少卷编号：$chapterUrl", siteId = SiteId.COPYNOVEL)
            val detail = fetchVolumeDetail(target.pathWord, volumeId)
            ensureVolumeAccessible(detail)
            return CopynovelParsers.buildChapterContentFromLines(
                pathWord = target.pathWord,
                detail = detail,
                targetEntryIndex = target.entryIndex,
                openLast = target.openLast,
            ) {
                if (detail.txtAddr.isBlank()) {
                    throw SiteException.ParseError("该卷暂未提供正文地址", siteId = SiteId.COPYNOVEL)
                }
                val textKey = "${detail.txtAddr}|${detail.txtEncoding}"
                volumeTextCache.getOrPutSuspend(textKey) {
                    val bytes = api.fetchContentBytes(detail.txtAddr)
                    CopynovelTextDecoder.splitLinesPreservingEmpty(
                        CopynovelTextDecoder.decode(bytes, detail.txtEncoding),
                    )
                }
            }
        }
    }

    override val linkResolver: LinkResolver = object : LinkResolver {
        override fun canHandle(url: String): Boolean {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
            val host = uri.host?.lowercase() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            return descriptor.matchesHost(host) && (scheme == "https" || scheme == "http")
        }

        override fun canonicalize(url: String): String? {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (!descriptor.matchesHost(host)) return null
            parseBooksParams(uri)?.let { (theme, author) ->
                return when {
                    theme != null -> "${CopynovelDescriptor.BASE_URL}/books?theme=$theme"
                    author != null -> "${CopynovelDescriptor.BASE_URL}/books?author=${HtmlUrlCleaner.encodeQueryParam(author)}"
                    else -> null
                }
            }
            val target = CopynovelModels.parseBookPath(uri.rawPath) ?: return null
            return if (target.volumeId != null) {
                val suffix = when {
                    target.openLast -> "${target.volumeId}-last"
                    target.entryIndex != null -> "${target.volumeId}-e${target.entryIndex}"
                    else -> target.volumeId
                }
                "${CopynovelDescriptor.BASE_URL}/book/${target.pathWord}/volume/$suffix"
            } else {
                "${CopynovelDescriptor.BASE_URL}/book/${target.pathWord}"
            }
        }

        private fun parseBooksParams(uri: URI): Pair<String?, String?>? {
            val path = uri.rawPath.orEmpty()
            if (!path.trim('/').equals("books", ignoreCase = true)) return null
            val params = HtmlUrlCleaner.parseQueryPairs(uri.rawQuery).toMap()
            val theme = CopynovelDescriptor.resolveThemeSlug(params["theme"])
            val author = params["author"]?.trim()?.takeIf { it.isNotEmpty() }
            return theme to author
        }

        override fun resolve(url: String): ResolvedLink? {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (!descriptor.matchesHost(host)) return null
            parseBooksParams(uri)?.let { (theme, author) ->
                if (theme != null) {
                    return ResolvedLink.Feed(FeedRequest(SiteId.COPYNOVEL, section = "theme_$theme", category = theme))
                }
                if (author != null) {
                    return ResolvedLink.Feed(FeedRequest(SiteId.COPYNOVEL, query = author, scope = SearchScope.AUTHOR))
                }
                return null
            }
            val canonical = canonicalize(url) ?: return null
            val target = CopynovelModels.parseBookPath(URI(canonical).rawPath) ?: return null
            val chId = target.volumeId?.let { volId ->
                target.entryIndex?.let { "$volId-e$it" } ?: if (target.openLast) "$volId-last" else volId
            }
            return ResolvedLink.Novel(
                siteId = SiteId.COPYNOVEL,
                id = target.pathWord,
                canonicalUrl = "${CopynovelDescriptor.BASE_URL}/book/${target.pathWord}",
                chapterId = chId,
                chapterUrl = if (chId != null) canonical else null,
            )
        }
    }

    private suspend fun fetchVolumeDetail(pathWord: String, volumeId: String): CopynovelModels.CopyVolumeDetail {
        val epoch = sessionStore?.authEpoch(SiteId.COPYNOVEL) ?: 0L
        val key = "$epoch:$pathWord:$volumeId"
        return volumeDetailCache.getOrPutSuspend(key) {
            val results = api.request("book/$pathWord/volume/$volumeId", api.detailQueryParams())
            CopynovelParsers.parseVolumeDetail(pathWord, results)
        }
    }

    private fun ensureVolumeAccessible(detail: CopynovelModels.CopyVolumeDetail) {
        if (!detail.isLocked) return
        if (!detail.isLoggedIn) {
            throw SiteException.AuthRequired("该分卷需验证拷贝账号，验证后仍可能受限", siteId = SiteId.COPYNOVEL)
        }
        throw SiteException.Forbidden(message = "已登录拷贝账号，该分卷仍不可访问", siteId = SiteId.COPYNOVEL)
    }

    private fun parseTarget(rawUrl: String): CopynovelModels.ParsedBookTarget? =
        runCatching { URI(rawUrl.trim()).rawPath }.getOrNull()?.let(CopynovelModels::parseBookPath)

    private companion object {
        private const val VOLUME_CACHE_TTL_MS = 10 * 60 * 1_000L
        private const val TEXT_CACHE_TTL_MS = 30 * 60 * 1_000L
    }
}
