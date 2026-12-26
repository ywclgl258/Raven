package com.raven.app.sites.comic

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject

/** Shared transport for CopyManga, its HotManga mirror and Relamanhua. */
internal class CopyApiTransport(
    private val httpClient: HttpClientAdapter,
    private val sessionStore: SiteSessionStore?,
    private val json: Json,
    private val displayName: String,
    private val siteId: SiteId = SiteId.MANGACOPY,
) {
    suspend fun <T> request(
        host: String,
        path: String,
        query: List<Pair<String, String>>,
        headers: Map<String, String>,
        authEpoch: Long? = null,
        decode: (CopyResponse) -> T,
    ): T {
        val builder = ComicUrl.parse("https://$host/api/v3")?.addPathSegments(path)
            ?: throw SiteException.ParseError("${displayName}接口地址无效", siteId = siteId)
        val url = query.fold(builder) { acc, (k, v) -> acc.addQueryParameter(k, v) }.toString()
        val pinnedHosts = if (siteId == SiteId.RELAMANHUA) {
            CopyHotApiSupport.HOTMANGA_API_HOSTS
        } else {
            CopyAppProtocol.COPY_API_HOSTS
        }
        val pinned = CopyAppProtocol.isPinnedApiHost(host, pinnedHosts)
        CopyAppProtocol.assertPinnedCredentialHost(host, headers, pinnedHosts)
        require(pinned || authEpoch == null)
        val response = try {
            CopyAppProtocol.getApiObject(
                httpClient,
                SiteHttpRequest(
                    url = url, siteId = siteId, kind = SiteRequestKind.API,
                    headers = headers, followRedirects = false,
                    allowCookies = pinned,
                    sessionScope = if (pinned) RequestSessionScope.SITE else RequestSessionScope.ISOLATED,
                    allowCache = authEpoch == null, authEpoch = authEpoch,
                ),
                displayName,
                sessionStore,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SiteException) {
            throw se
        } catch (e: Exception) {
            throw SiteException.Network(
                message = "${displayName}接口请求失败：${e.message ?: "未知错误"}",
                siteId = siteId,
                cause = e,
            )
        }
        response.throwIfNotSuccessful(siteId, displayName)
        if (response.code == 210) CopyAppProtocol.parseApiErrorOrNull(210, "", siteId)?.let { throw it }
        val publicPath = path.takeIf {
            response.code == 200 && authEpoch == null && (!pinned || sessionStore?.hasSession(siteId) != true)
        }
        return decode(CopyResponse(response.bodyText().removePrefix("\uFEFF"), json, publicPath, siteId, displayName))
    }
}

internal class CopyResponse(
    private val body: String,
    private val json: Json,
    private val publicPath: String?,
    private val siteId: SiteId,
    private val displayName: String,
) {
    fun feed(descriptor: SiteDescriptor): CopyFeedRows {
        if (publicPath == "comics" || publicPath == "recs" || publicPath == "ranks" ||
            publicPath == "search/comic" || publicPath == "update/newest"
        ) {
            CopyHotParsers.nativeFeed(body, descriptor.baseUrl, siteId)?.let { return it }
        }
        return results().feedRows(descriptor)
    }

    fun home(descriptor: SiteDescriptor): CopyHomeRows {
        if (publicPath == "h5/homeIndex2" || publicPath == "h5/discoverIndex/freeComic") {
            CopyHotParsers.nativeHome(body, descriptor)?.let { return it }
        }
        return results().homeRows(descriptor)
    }

    fun results(): JsonObject {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw SiteException.ParseError("${displayName}接口数据格式异常", siteId = siteId)
        val code = root.safeInt("code") ?: 200
        if (code != 200) {
            val apiMsg = root.safeString("message")
            CopyHotApiSupport.parseApiErrorOrNull(code, apiMsg, siteId)?.let { throw it }
        }
        return root.safeObject("results")
            ?: throw SiteException.ParseError("${displayName}接口返回缺少 results", siteId = siteId)
    }
}
