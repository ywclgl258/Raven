package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.copyHostOrder
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/** Independent HotManga transport for Mangacopy fallback requests. */
internal class CopyHotFallbackStrategy(
    private val httpClient: HttpClientAdapter,
    private val transport: CopyApiTransport,
    clockMs: () -> Long,
) {
    private val hotFallbackRouter = MirrorLeaseRouter(
        hosts = CopyHotApiSupport.HOTMANGA_API_HOSTS,
        clockMs = clockMs,
    )

    suspend fun request(
        path: String,
        query: List<Pair<String, String>>,
    ): JsonObject = requestDecoded(path, query, decode = CopyResponse::results)

    suspend fun <T> requestDecoded(
        path: String,
        query: List<Pair<String, String>>,
        maxAttempts: Int = MAX_HOT_FALLBACK_ATTEMPTS,
        decode: (CopyResponse) -> T,
    ): T {
        val routeKey = httpClient.currentRouteKey(
            CopyHotApiSupport.HOTMANGA_API_HOSTS.map { "https://$it/api/v3/comics" },
        )
        val ordered = hotFallbackRouter.copyHostOrder(
            routeKey, CopyHotApiSupport.HOTMANGA_API_HOSTS, minOf(maxAttempts, MAX_HOT_FALLBACK_ATTEMPTS),
        )

        val headers = CopyHotApiSupport.buildHotmangaHeaders()
        var lastError: Throwable? = null
        for (host in ordered) {
            try {
                val results = transport.request(
                    host = host,
                    path = path,
                    query = query,
                    headers = headers,
                    decode = decode,
                )
                hotFallbackRouter.reportHostSuccess(host, routeKey)
                return results
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                if (error is SiteException.Cancelled) throw error
                hotFallbackRouter.reportHostFailure(host, routeKey, error)
                if (CopyAppProtocol.repeatedInvalidResponse(lastError, error)) throw error
                lastError = error
            }
        }
        throw lastError ?: SiteException.Network("拷贝漫画备用节点不可用", siteId = SiteId.MANGACOPY)
    }

    private companion object {
        private const val MAX_HOT_FALLBACK_ATTEMPTS = 3
    }
}
