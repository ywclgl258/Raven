package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.MirrorHostGroup
import com.raven.app.core.sitespi.MirrorLeaseRouter

/**
 * Owns the Copy API mirror lease and its existing per-host cooldown. A business-code 210 is
 * classified as a challenge by the transport and reported through the same router as other
 * host failures. The router chooses the preferred host and the remaining candidates stay eligible.
 */
internal class Copy210CooldownState(
    private val httpClient: HttpClientAdapter,
    clockMs: () -> Long,
) {
    val router = MirrorLeaseRouter(
        hosts = CopyHotApiSupport.COPY_API_HOSTS,
        clockMs = clockMs,
        remoteHostGroup = MirrorHostGroup.API,
    )

    data class Attempts(val routeKey: String, val hosts: List<String>)

    suspend fun attempts(dynamicHosts: List<String>, includeRemoteCandidates: Boolean): Attempts {
        val builtInHosts = CopyHotApiSupport.COPY_API_HOSTS
        val candidates = buildList {
            if (includeRemoteCandidates) {
                router.candidateHosts().forEach { if (it !in builtInHosts) add(it) }
            }
            dynamicHosts.forEach { if (it !in this) add(it) }
            builtInHosts.forEach { if (it !in this) add(it) }
        }
        val routeKey = httpClient.currentRouteKey(candidates.map { "https://$it/api/v3/comics" })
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
