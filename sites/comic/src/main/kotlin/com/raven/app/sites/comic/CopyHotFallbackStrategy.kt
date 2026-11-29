package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.MirrorLeaseRouter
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
    ): JsonObject {
        val routeKey = httpClient.currentRouteKey(
            CopyHotApiSupport.HOTMANGA_API_HOSTS.map { "https://$it/api/v3/comics" },
        )
        val preferred = hotFallbackRouter.activeHost(routeKey)
        val ordered = buildList {
            if (preferred.isNotBlank()) add(preferred)
            CopyHotApiSupport.HOTMANGA_API_HOSTS.forEach { if (it !in this) add(it) }
        }.take(MAX_HOT_FALLBACK_ATTEMPTS)

        val headers = CopyHotApiSupport.buildHotmangaHeaders()
        var lastError: Throwable? = null
        for (host in ordered) {
            try {
                val results = transport.request(
                    host = host,
                    path = path,
                    query = query,
                    headers = headers,
                )
                hotFallbackRouter.reportHostSuccess(host, routeKey)
                return results
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                hotFallbackRouter.reportHostFailure(host, routeKey, error)
                lastError = error
            }
        }
        throw lastError ?: SiteException.Network("拷贝漫画备用节点不可用", siteId = SiteId.MANGACOPY)
    }

    private companion object {
        private const val MAX_HOT_FALLBACK_ATTEMPTS = 3
    }
}
