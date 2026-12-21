package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.common.SearchQueryProfile
import com.raven.app.core.common.SearchScriptHint
import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoEpisode
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SitePageRoutes
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.publicMediaUrl
import java.io.IOException
import java.net.URI
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal data class AnimeLink(val series: String, val source: String = "", val episode: Int = 1) {
    val id get() = if (source.isEmpty() && episode == 1) series else "$series:$source:$episode"
}

internal data class Episode(val link: AnimeLink, val line: String, val label: String)

internal fun RustParsers.Frame.episodes(key: String): List<Episode> = buildList {
    while (hasRemaining()) {
        val number = int()
        val code = text()
        require(number > 0 && code.isNotBlank())
        add(Episode(AnimeLink(key, code, number), text(), text()))
    }
}

internal data class AnimeSeries(
    val item: MediaItem,
    val description: String,
    val episodes: List<Episode>,
    val preferredLine: String? = null,
) {
    fun select(target: AnimeLink): Episode? {
        RustParsers.request(109, {
            int(target.episode)
            text(target.source)
            int(if (preferredLine == null) 0 else 1)
            preferredLine?.let { text(it) }
            int(episodes.size)
            episodes.forEach {
                int(it.link.episode)
                text(it.link.source)
                text(it.line)
            }
        }) {
            int().also { require(it == -1 || it in episodes.indices) }
        }?.let { return episodes.getOrNull(it) }
        val candidates = episodes.filter { it.link.episode == target.episode }
        if (target.source.isNotEmpty()) return candidates.firstOrNull { it.link.source == target.source }
        return candidates.firstOrNull { it.line == preferredLine } ?: candidates.firstOrNull()
    }
}

internal abstract class AnimeSite(
    protected val http: HttpClientAdapter,
    site: SiteId,
    name: String,
    host: String,
    sections: List<SiteSectionSpec>,
    domains: Set<String>,
) : SitePageRoutes(
    SiteDescriptor(
        id = site, displayName = name, primaryKind = MediaKind.VIDEO, defaultHost = host,
        sections = sections,
        capabilities = setOf(
            SiteCapability.FEED, SiteCapability.EXPLORE, SiteCapability.SEARCH, SiteCapability.CHALLENGE_VERIFICATION,
        ),
        networkProfile = SiteNetworkProfile(
            referer = "https://$host/", mediaReferer = "https://$host/", mediaDomains = domains,
            useBrowserChallengeHtml = true,
        ),
    ),
), SitePlugin, FeedSource, SearchSource, VideoSource {
    protected val base = descriptor.baseUrl
    private val seriesCache = LruCache<String, AnimeSeries>(maxEntries = 32, ttlMs = 10 * 60_000L)
    override val searchQueryProfile = SearchQueryProfile(enabled = true, scriptHint = SearchScriptHint.ZH_HANT)
    override val feedSource: FeedSource get() = this
    override val searchSource: SearchSource get() = this
    override val videoSource: VideoSource get() = this
    override val linkResolver get() = this

    protected abstract fun videoLink(uri: URI): AnimeLink?
    protected abstract fun videoUrl(link: AnimeLink): String
    protected abstract fun listing(uri: URI): FeedRequest?
    protected abstract suspend fun series(key: String): AnimeSeries
    protected abstract suspend fun stream(link: AnimeLink): VideoStream?

    final override fun parse(uri: URI): ResolvedLink? {
        val link = videoLink(uri)
        if (link != null) return ResolvedLink.Video(id, link.id, videoUrl(link))
        return listing(uri)?.let { ResolvedLink.Feed(it) }
    }

    protected fun section(key: String?) = descriptor.sections.firstOrNull { it.id == (key ?: descriptor.sections.first().id) }

    override suspend fun loadHome(language: ComicLanguage): HomeFeed {
        val first = descriptor.sections.first()
        val request = FeedRequest(id, first.id, language = language)
        return VideoSiteSupport.buildHomeFeed(id, first.title, loadFeed(request), request)
    }

    override suspend fun search(request: FeedRequest): FeedPage =
        if (request.query.isNullOrBlank()) FeedPage(items = emptyList()) else loadFeed(request)

    protected fun parseJson(body: String): JsonObject = try {
        Json.parseToJsonElement(body) as? JsonObject ?: throw SiteException.ParseError("番剧数据格式异常", id)
    } catch (e: SerializationException) {
        throw SiteException.ParseError("番剧数据解析失败", id, e)
    }

    protected fun media(raw: String, type: String = ""): VideoStream? {
        val url = descriptor.publicMediaUrl(base, raw) ?: return null
        return nativeVideoStream(url, type)
    }

    final override suspend fun loadVideoDetail(url: String): VideoDetail {
        val target = descriptor.pageUriOrNull(url)?.let(::videoLink)
            ?: throw SiteException.Unsupported("番剧链接无效", id)
        val show = seriesCache.getOrPutSuspend(target.series) { series(target.series) }
        val selected = show.select(target) ?: throw SiteException.NotFound("该集已下架或尚未更新", id)
        val item = show.item.episode(selected)
        val playback = try {
            stream(selected.link)
        } catch (e: SiteException) {
            if (e is SiteException.Forbidden || e is SiteException.AuthRequired || e is SiteException.RateLimited) throw e
            return detail(show, selected, item, null, "线路暂不可用")
        } catch (e: IOException) {
            return detail(show, selected, item, null, "播放线路连接失败")
        }
        return detail(show, selected, item, playback)
    }

    private fun detail(show: AnimeSeries, selected: Episode, item: MediaItem, stream: VideoStream?, reason: String = "") =
        VideoDetail(
            item = item,
            description = show.description,
            streams = listOfNotNull(stream),
            externalPlayers = listOf(ExternalPlayerLink("原站播放", item.url, reason.ifBlank { descriptor.displayName })),
            related = episodeWindow(show.episodes, selected).map { show.item.episode(it) },
        )

    private fun MediaItem.episode(ep: Episode) = copy(
        id = ep.link.id, url = videoUrl(ep.link), title = "$title · ${ep.label}",
        extra = extra + mapOf(VideoEpisode.LINE to ep.line, VideoEpisode.LABEL to ep.label),
    )

    // The isolated plugin boundary accepts at most 1,000 items including the current episode.
    private fun episodeWindow(episodes: List<Episode>, selected: Episode): List<Episode> {
        if (episodes.size <= RELATED_EPISODE_LIMIT) return episodes
        nativeEpisodeWindow(episodes, selected)?.let { return it }
        val lines = episodes.groupBy { it.link.source }.values
            .sortedByDescending { it.first().link.source == selected.link.source }.take(RELATED_EPISODE_LIMIT)
        val size = RELATED_EPISODE_LIMIT / lines.size
        return lines.flatMap { line ->
            val index = line.indexOfFirst { it.link.episode == selected.link.episode }
            val start = (index - size / 2).coerceIn(0, (line.size - size).coerceAtLeast(0))
            line.subList(start, minOf(start + size, line.size))
        }
    }
}

private const val RELATED_EPISODE_LIMIT = 999

internal fun nativeEpisodeWindow(episodes: List<Episode>, selected: Episode): List<Episode>? =
    RustParsers.request(421, {
        int(RELATED_EPISODE_LIMIT)
        text(selected.link.source)
        int(selected.link.episode)
        int(episodes.size)
        episodes.forEach {
            text(it.link.source)
            int(it.link.episode)
        }
    }) { indices(episodes.size).map(episodes::get) }
