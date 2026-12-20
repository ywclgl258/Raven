package com.raven.app.sites.audio

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.core.sitespi.stringOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import com.raven.app.core.sitespi.safeArray

internal fun asmrVideoSource(plugin: Asmr100SitePlugin): VideoSource = object : VideoSource {
    override suspend fun loadVideoDetail(url: String): VideoDetail = coroutineScope {
        val workId = Asmr100SitePlugin.extractWorkId(url)
            ?: throw SiteException.ParseError("无法识别音声作品地址：$url", siteId = Asmr100SitePlugin.SITE_ID)
        val numericId = plugin.resolveNumericWorkId(workId)
            ?: throw SiteException.ParseError(
                "未在 ASMR Online 索引中找到 $workId，可能已下架",
                siteId = Asmr100SitePlugin.SITE_ID,
            )
        val workDeferred = async {
            plugin.parseJsonObject(plugin.getApiJson("${Asmr100SitePlugin.API_BASE}/api/work/$numericId"))
        }
        val tracksDeferred = async {
            plugin.parseJsonNodes(
                plugin.getApiJson("${Asmr100SitePlugin.API_BASE}/api/tracks/$numericId?v=2"),
            )
        }
        val workJson = workDeferred.await()
        val authors = Asmr100Parsers.voiceActorsFrom(workJson)
        val parsedItem = Asmr100Parsers.workItemFromJson(workJson, preferMainCover = true)
        val relatedDeferred = async {
            plugin.loadRelatedWorks(
                currentWorkId = workId,
                primaryVa = authors.firstOrNull()?.name,
                circleName = parsedItem?.author?.name,
            )
        }
        val tracksNodes = tracksDeferred.await()

        val trackSummary = Asmr100Parsers.parseTrackTree(tracksNodes)
        val imageOnly = trackSummary.imageCount > 0 && tracksNodes.all { it.stringOrNull("type") == "image" }
        if (trackSummary.streams.isEmpty() && !imageOnly) {
            throw SiteException.ParseError(
                "作品没有可播放的音轨，可能已下架或为空",
                siteId = Asmr100SitePlugin.SITE_ID,
            )
        }

        val baseExtra = buildMap<String, String> {
            parsedItem?.extra?.let(::putAll)
            put(Asmr100SitePlugin.EXTRA_API_ID, numericId.toString())
            if (trackSummary.subtitleCount > 0) {
                put(Asmr100Parsers.EXTRA_SUBTITLE_COUNT, trackSummary.subtitleCount.toString())
            }
            if (trackSummary.scriptCount > 0) {
                put(Asmr100Parsers.EXTRA_SCRIPT_COUNT, trackSummary.scriptCount.toString())
            }
            if (trackSummary.imageCount > 0) {
                put(Asmr100Parsers.EXTRA_IMAGE_COUNT, trackSummary.imageCount.toString())
            }
        }
        val item = parsedItem
            ?.copy(
                id = workId,
                url = "${Asmr100SitePlugin.BASE_URL}/work/$workId",
                durationSeconds = parsedItem.durationSeconds
                    ?: trackSummary.totalDurationSeconds.takeIf { it > 0 },
                extra = baseExtra,
            )
            ?: MediaItem(
                siteId = Asmr100SitePlugin.SITE_ID,
                id = workId,
                url = "${Asmr100SitePlugin.BASE_URL}/work/$workId",
                kind = MediaKind.AUDIO,
                title = "音声 $workId",
                durationSeconds = trackSummary.totalDurationSeconds.takeIf { it > 0 },
                extra = baseExtra,
            )

        val displayTags = Asmr100Parsers.parseWorkTags(workJson.safeArray("tags"), includeI18nAliases = false)
        val categories = Asmr100Parsers.buildWorkCategories(workJson)
        val description = Asmr100Parsers.buildWorkDescription(workJson, workId, trackSummary)
        val editionRelated = Asmr100Parsers.parseRelatedEditions(workJson, workId)
        val fetchedRelated = relatedDeferred.await()
        val related = (editionRelated + fetchedRelated)
            .filterNot { it.id.equals(workId, ignoreCase = true) }
            .distinctBy { it.id }
            .take(Asmr100QueryBuilder.RELATED_PAGE_SIZE)

        VideoDetail(
            item = item,
            description = description,
            streams = trackSummary.streams,
            downloadStreams = trackSummary.downloadStreams,
            tags = displayTags.ifEmpty { item.tags },
            authors = authors,
            categories = categories,
            related = related,
        )
    }

    override suspend fun refreshStreams(url: String): List<VideoStream> {
        val summary = refreshTrackSummary(url)
        if (summary.streams.isEmpty()) {
            throw SiteException.Unsupported("作品没有可播放的音轨", siteId = Asmr100SitePlugin.SITE_ID)
        }
        return summary.streams
    }

    override suspend fun refreshDownloadStreams(url: String): List<VideoStream> {
        val summary = refreshTrackSummary(url)
        return (summary.downloadStreams + summary.streams).distinctBy { it.url }
    }

    private suspend fun refreshTrackSummary(url: String): Asmr100TrackSummary {
        val workId = Asmr100SitePlugin.extractWorkId(url)
            ?: throw SiteException.ParseError("无法识别音声作品地址：$url", siteId = Asmr100SitePlugin.SITE_ID)
        val numericId = plugin.resolveNumericWorkId(workId)
            ?: throw SiteException.ParseError("未找到音声作品 $workId", siteId = Asmr100SitePlugin.SITE_ID)
        val tracksNodes = plugin.parseJsonNodes(
            plugin.getApiJson("${Asmr100SitePlugin.API_BASE}/api/tracks/$numericId?v=2"),
        )
        return Asmr100Parsers.parseTrackTree(tracksNodes)
    }
}

internal fun asmrLinkResolver(plugin: Asmr100SitePlugin): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean =
        UrlSanitizer.extractHost(url)?.let(plugin.descriptor::matchesHost) == true

    override fun canonicalize(url: String): String? {
        if (!canHandle(url)) return null
        Asmr100SitePlugin.extractWorkId(url)?.let { return "${Asmr100SitePlugin.BASE_URL}/work/$it" }
        return UrlSanitizer.normalizeHttpsUrl(url)
    }

    override fun resolve(url: String): ResolvedLink? = Asmr100Parsers.resolveShareLink(url)
}
