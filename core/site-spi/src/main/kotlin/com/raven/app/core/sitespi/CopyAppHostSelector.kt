package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteException

/**
 * Copy API mirror lease & per-host failure cooldown coordinator shared by CopyManga and CopyNovel.
 */
class CopyAppHostSelector(
    private val httpClient: HttpClientAdapter,
    clockMs: () -> Long,
    private val probePath: String = "/api/v3/comics",
) {
    val router = MirrorLeaseRouter(
        hosts = CopyAppProtocol.COPY_API_HOSTS,
        clockMs = clockMs,
        remoteHostGroup = MirrorHostGroup.API,
    )

    data class Attempts(val routeKey: String, val hosts: List<String>)

    suspend fun attempts(dynamicHosts: List<String>, includeRemoteCandidates: Boolean): Attempts {
        val builtInHosts = CopyAppProtocol.COPY_API_HOSTS
        val candidates = buildList {
            if (includeRemoteCandidates) {
                router.candidateHosts().forEach { if (it !in builtInHosts) add(it) }
            }
            dynamicHosts.forEach { if (it !in this) add(it) }
            builtInHosts.forEach { if (it !in this) add(it) }
        }
        val routeKey = httpClient.currentRouteKey(candidates.map { "https://$it$probePath" })
        val preferred = router.activeHost(routeKey)
        val ordered = buildList {
            if (preferred in candidates) add(preferred)
            candidates.forEach { if (it !in this) add(it) }
        }.take(MAX_COPY_HOST_ATTEMPTS)
        return Attempts(routeKey, ordered)
    }

    fun recordFailure(host: String, routeKey: String, current: Throwable?, incoming: Throwable): Throwable {
        router.reportHostFailure(host, routeKey, incoming)
        if (current == null) return incoming
        return if (rank(incoming) >= rank(current)) incoming else current
    }

    private fun rank(error: Throwable): Int = when (error) {
        is SiteException.Forbidden -> if (error.isChallenge) 6 else 5
        is SiteException.RateLimited -> 5
        is SiteException.AuthRequired -> 4
        is SiteException.ParseError -> 3
        is SiteException.TlsError -> 2
        is SiteException.Network -> 1
        else -> 0
    }

    private companion object {
        private const val MAX_COPY_HOST_ATTEMPTS = 4
    }
}
