package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.sites.video.IwaraPayloadParser.arr
import com.raven.app.sites.video.IwaraSitePlugin.Companion.BASE_URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class IwaraApi(
    private val http: HttpClientAdapter,
    private val authProvider: AuthProvider,
    private val rateLimitBackoffMs: Long,
) {
    suspend fun fetchObject(url: String, allowCache: Boolean = true, authEpoch: Long? = null): JsonObject =
        decodeObject(fetchBody(url, allowCache = allowCache, authEpoch = authEpoch).second)

    suspend fun fetchCommentBody(url: String, authEpoch: Long): String =
        fetchBody(url, allowCache = false, authEpoch = authEpoch).second

    fun decodeObject(text: String): JsonObject =
        decodeBody(text) as? JsonObject
            ?: throw SiteException.ParseError("站点返回了非 JSON 对象结构", siteId = SiteId.IWARA)

    suspend fun fetchSignedSourceList(url: String, signatureHeaders: Map<String, String>): JsonArray =
        fetchJson(url, extraHeaders = signatureHeaders, allowCache = false).second as? JsonArray
            ?: throw SiteException.ParseError("站点返回了非 JSON 数组结构", siteId = SiteId.IWARA)

    suspend fun fetchFeed(url: String, authEpoch: Long? = null): Pair<Boolean, JsonElement> =
        fetchJson(url, allowCache = authEpoch == null, authEpoch = authEpoch)

    suspend fun fetchPublicPage(url: String, request: FeedRequest, gallery: Boolean): FeedPage {
        val (cached, text) = fetchBody(url, allowCache = true)
        IwaraFeed.publicPage(text, request, gallery, cached)?.let { return it }
        val data = decodeBody(text)
        return if (gallery) IwaraFeed.parseImageFeed(data, request, cached)
        else IwaraFeed.parseVideoFeed(data, request, cached)
    }

    private suspend fun fetchJson(
        url: String,
        extraHeaders: Map<String, String> = emptyMap(),
        allowCache: Boolean,
        authEpoch: Long? = null,
    ): Pair<Boolean, JsonElement> {
        val (cached, text) = fetchBody(url, extraHeaders, allowCache, authEpoch)
        return cached to decodeBody(text)
    }

    private suspend fun fetchBody(
        url: String,
        extraHeaders: Map<String, String> = emptyMap(),
        allowCache: Boolean,
        authEpoch: Long? = null,
    ): Pair<Boolean, String> {
        val host = UrlSanitizer.extractHost(url).orEmpty()
        val probe = SiteHttpRequest(url = url, siteId = SiteId.IWARA, allowCache = allowCache, authEpoch = authEpoch)
        val headers = authProvider.decorateRequestHeaders(probe, host) + extraHeaders
        val (response, text) = VideoSiteSupport.fetchApiText(
            http = http,
            siteId = SiteId.IWARA,
            url = url,
            headers = headers,
            allowCache = allowCache,
            authEpoch = authEpoch,
            rateLimitBackoffMs = rateLimitBackoffMs,
        )
        return response.fromCache to text
    }

    private fun decodeBody(text: String): JsonElement {
        val element = try {
            IwaraPayloadParser.parseJson(text)
        } catch (e: Exception) {
            throw SiteException.ParseError("站点返回了非 JSON 数据，请稍后重试或调整网络", siteId = SiteId.IWARA, cause = e)
        }
        if (element !is JsonObject && element !is JsonArray) {
            throw SiteException.ParseError("站点返回了非 JSON 数据，请稍后重试或调整网络", siteId = SiteId.IWARA)
        }
        return element
    }

    suspend fun fetchOptionalResults(url: String, authEpoch: Long? = null): JsonArray = try {
        withTimeoutOrNull(1_200L) { fetchObject(url, authEpoch = authEpoch).arr("results") } ?: run {
            RavenLog.w(TAG, "Iwara optional request timed out")
            JsonArray(emptyList())
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (error: Exception) {
        RavenLog.w(TAG, "Iwara optional request failed: ${error.javaClass.simpleName}")
        JsonArray(emptyList())
    }

    suspend fun fetchFrontendScript(): String? {
        val (_, homeHtml) = VideoSiteSupport.fetchHtml(
            http = http,
            siteId = SiteId.IWARA,
            url = BASE_URL,
            allowCache = false,
            rateLimitBackoffMs = rateLimitBackoffMs,
        )
        val scriptPath = IwaraPayloadParser.extractMainScriptPath(homeHtml) ?: return null
        val scriptUrl = VideoSiteSupport.resolveAbsolute(BASE_URL, scriptPath)
        if (scriptUrl.isBlank()) return null
        return VideoSiteSupport.fetchApiText(
            http = http,
            siteId = SiteId.IWARA,
            url = scriptUrl,
            allowCache = false,
            rateLimitBackoffMs = rateLimitBackoffMs,
        ).second
    }

    private companion object {
        const val TAG = "IwaraSitePlugin"
    }
}
