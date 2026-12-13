package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.VideoSource
import com.raven.app.sites.video.IwaraPayloadParser.bool
import com.raven.app.sites.video.IwaraPayloadParser.str
import com.raven.app.sites.video.IwaraSitePlugin.Companion.API_BASE
import com.raven.app.sites.video.IwaraSitePlugin.Companion.DEFAULT_SALT
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class IwaraVideoSource(
    private val api: IwaraApi,
    private val clockMs: () -> Long,
) : VideoSource {
    private val saltMutex = Mutex()
    @Volatile
    private var currentSalt: String = DEFAULT_SALT
    private var lastSaltCheckMs: Long = Long.MIN_VALUE / 2

    override suspend fun loadVideoDetail(url: String): VideoDetail = coroutineScope {
        val endpoint = videoEndpoint(url)
        val metadata = api.fetchObject(endpoint)
        val fileUrl = requirePlayableFileUrl(metadata)
        val relatedDeferred = async { api.fetchOptionalResults("$endpoint/related") }
        val commentsDeferred = async { api.fetchOptionalResults("$endpoint/comments?limit=12&page=0") }
        val sources = fetchSignedSources(fileUrl)
        IwaraDetailParser.parseVideoDetail(metadata, sources, relatedDeferred.await(), commentsDeferred.await())
    }

    override suspend fun refreshStreams(url: String): List<VideoStream> {
        val (metadata, sources) = loadVideoMetadataAndSources(url)
        val streams = IwaraDetailParser.buildVideoStreams(metadata, sources, download = false)
        if (streams.isEmpty()) {
            throw SiteException.ParseError("Iwara 没有可用的 HTTPS 视频源，请稍后重试", siteId = SiteId.IWARA)
        }
        return streams
    }

    override suspend fun refreshDownloadStreams(url: String): List<VideoStream> {
        val (metadata, sources) = loadVideoMetadataAndSources(url)
        val downloads = IwaraDetailParser.buildVideoStreams(metadata, sources, download = true)
        val playback = IwaraDetailParser.buildVideoStreams(metadata, sources, download = false)
        return (downloads + playback).distinct()
    }

    private suspend fun loadVideoMetadataAndSources(url: String): Pair<JsonObject, JsonArray> {
        val metadata = api.fetchObject(videoEndpoint(url), allowCache = false)
        return metadata to fetchSignedSources(requirePlayableFileUrl(metadata))
    }

    private fun videoEndpoint(url: String): String {
        val id = IwaraLinkResolver.extractMediaId(url, "video")
            ?: throw SiteException.ParseError("无法识别 Iwara 视频地址", siteId = SiteId.IWARA)
        return "$API_BASE/video/$id"
    }

    private fun requirePlayableFileUrl(metadata: JsonObject): String {
        if (metadata.str("embedUrl").isNotBlank()) {
            throw SiteException.Unsupported("该视频为外站嵌入，暂不支持在应用内播放", siteId = SiteId.IWARA)
        }
        val fileUrl = metadata.str("fileUrl")
        if (fileUrl.isNotBlank()) return fileUrl
        if (metadata.bool("private") == true) {
            throw SiteException.AuthRequired("该视频需要登录或作者授权，当前仅支持公开视频", siteId = SiteId.IWARA)
        }
        throw SiteException.NotFound("视频没有可用片源，可能尚在转码或已被移除", siteId = SiteId.IWARA)
    }

    /** The new frontend salt is committed only after the retry returns a Source stream. */
    private suspend fun fetchSignedSources(fileUrl: String): JsonArray {
        val usedSalt = currentSalt
        val first = fetchSourcesWithSalt(fileUrl, usedSalt)
        if (first.isEmpty() || hasSourceStream(first)) return first
        val replacement = refreshSalt(usedSalt) ?: return first
        val retried = try {
            fetchSourcesWithSalt(fileUrl, replacement)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            RavenLog.d("IwaraVideoSource", "Source refresh unavailable, using previous result")
            return first
        }
        if (!hasSourceStream(retried)) return first
        saltMutex.withLock {
            currentSalt = replacement
        }
        return retried
    }

    private suspend fun fetchSourcesWithSalt(fileUrl: String, salt: String): JsonArray =
        api.fetchSignedSourceList(fileUrl, buildSignatureHeaders(fileUrl, salt))

    private suspend fun refreshSalt(usedSalt: String): String? = saltMutex.withLock {
        if (currentSalt != usedSalt) return@withLock currentSalt
        val now = clockMs()
        if (now - lastSaltCheckMs < SALT_REFRESH_COOLDOWN_MS) return@withLock null
        lastSaltCheckMs = now
        try {
            withTimeoutOrNull(5_000L) {
                api.fetchFrontendScript()?.let(IwaraPayloadParser::extractSaltFromScript)?.takeIf { it != usedSalt }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            RavenLog.d("IwaraVideoSource", "Could not refresh source metadata")
            null
        }
    }

    companion object {
        private const val SALT_REFRESH_COOLDOWN_MS: Long = 10L * 60L * 1000L
        private val FILE_HOSTS = setOf("files.iwara.tv", "filesq.iwara.tv")

        fun buildSignatureHeaders(fileUrl: String, salt: String): Map<String, String> {
            val uri = UrlSanitizer.parseUriOrNull(fileUrl)
                ?: throw SiteException.ParseError("Iwara 返回了无法识别的文件地址", siteId = SiteId.IWARA)
            val host = uri.host?.lowercase().orEmpty()
            val parts = VideoSiteSupport.pathSegments(uri)
            if (!uri.scheme.equals("https", ignoreCase = true) || host !in FILE_HOSTS || parts.firstOrNull() != "file") {
                throw SiteException.ParseError("Iwara 返回了无法识别的文件地址", siteId = SiteId.IWARA)
            }
            val fileId = parts.lastOrNull()?.takeIf { it.isNotBlank() }
                ?: throw SiteException.ParseError("Iwara 文件 ID 缺失", siteId = SiteId.IWARA)
            val expires = VideoSiteSupport.queryParam(uri, "expires")?.takeIf { it.toLongOrNull() != null }
                ?: throw SiteException.ParseError("Iwara 文件地址缺少有效期", siteId = SiteId.IWARA)
            return mapOf("X-Version" to sha1Hex("${fileId}_${expires}_$salt"))
        }

        fun sha1Hex(input: String): String = MessageDigest.getInstance("SHA-1")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        fun hasSourceStream(sources: JsonArray): Boolean =
            sources.any { it is JsonObject && it.str("name").equals("Source", ignoreCase = true) }
    }
}
