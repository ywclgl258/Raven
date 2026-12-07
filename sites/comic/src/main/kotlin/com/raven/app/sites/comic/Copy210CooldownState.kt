package com.raven.app.sites.comic

import com.raven.app.core.sitespi.CopyAppHostSelector
import com.raven.app.core.sitespi.HttpClientAdapter

/**
 * Owns the Copy API mirror lease and its existing per-host cooldown, delegating to [CopyAppHostSelector].
 */
internal class Copy210CooldownState(
    httpClient: HttpClientAdapter,
    clockMs: () -> Long,
) {
    private val selector = CopyAppHostSelector(httpClient, clockMs, probePath = "/api/v3/comics")
    val router = selector.router

    data class Attempts(val routeKey: String, val hosts: List<String>)

    suspend fun attempts(dynamicHosts: List<String>, includeRemoteCandidates: Boolean): Attempts {
        val result = selector.attempts(dynamicHosts, includeRemoteCandidates)
        return Attempts(result.routeKey, result.hosts)
    }

    fun recordFailure(host: String, routeKey: String, current: Throwable?, incoming: Throwable): Throwable =
        selector.recordFailure(host, routeKey, current, incoming)
}
