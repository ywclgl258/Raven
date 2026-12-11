package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject

/** Shared response handling for Mangacopy's two JSON API transports. */
internal class CopyApiTransport(
    private val httpClient: HttpClientAdapter,
    private val sessionStore: SiteSessionStore?,
    private val json: Json,
    private val displayName: String,
) {
    suspend fun request(
        host: String,
        path: String,
        query: List<Pair<String, String>>,
        headers: Map<String, String>,
        authEpoch: Long? = null,
    ): JsonObject {
        val builder = ComicUrl.parse("https://$host/api/v3")?.addPathSegments(path)
            ?: throw SiteException.ParseError("拷贝漫画接口地址无效", siteId = SiteId.MANGACOPY)
        val url = query.fold(builder) { acc, (k, v) -> acc.addQueryParameter(k, v) }.toString()
        if (authEpoch != null && sessionStore?.authEpoch(SiteId.MANGACOPY) != authEpoch) {
            throw SiteException.Cancelled("拷贝漫画会话已切换", siteId = SiteId.MANGACOPY)
        }
        val response = try {
            httpClient.getText(
                url = url,
                siteId = SiteId.MANGACOPY,
                kind = SiteRequestKind.API,
                headers = headers,
                allowCache = authEpoch == null,
                authEpoch = authEpoch,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SiteException) {
            throw se
        } catch (e: Exception) {
            throw SiteException.Network(
                message = "拷贝漫画接口请求失败：${e.message ?: "未知错误"}",
                siteId = SiteId.MANGACOPY,
                cause = e,
            )
        }
        if (authEpoch != null && sessionStore?.authEpoch(SiteId.MANGACOPY) != authEpoch) {
            throw SiteException.Cancelled("拷贝漫画会话已切换", siteId = SiteId.MANGACOPY)
        }
        response.throwIfNotSuccessful(SiteId.MANGACOPY, displayName)
        val root = runCatching { json.parseToJsonElement(response.bodyText()).jsonObject }.getOrNull()
            ?: throw SiteException.ParseError("拷贝漫画接口数据格式异常", siteId = SiteId.MANGACOPY)
        val code = root.safeInt("code") ?: 200
        if (code != 200) {
            val apiMsg = root.safeString("message")
            CopyHotApiSupport.parseApiErrorOrNull(code, apiMsg, SiteId.MANGACOPY)?.let { throw it }
        }
        return root.safeObject("results") ?: JsonObject(emptyMap())
    }
}
