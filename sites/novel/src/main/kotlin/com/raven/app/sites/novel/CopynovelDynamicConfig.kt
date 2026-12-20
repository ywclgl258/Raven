package com.raven.app.sites.novel

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray

/** Lazily refreshes dynamic CopyManga API hosts and app version with a 10-minute cooldown. */
internal class CopynovelDynamicConfig(
    private val httpClient: HttpClientAdapter,
    private val json: Json,
    private val clockMs: () -> Long,
) {
    private val mutex = Mutex()

    @Volatile var dynamicHosts: List<String> = emptyList()
        private set

    @Volatile var appVersion: String = CopyAppProtocol.DEFAULT_COPY_APP_VERSION
        private set

    @Volatile private var lastRefreshAtMs: Long = 0L

    suspend fun maybeRefresh(activeHost: String, headers: Map<String, String>, authEpoch: Long?) {
        val now = clockMs()
        if (now - lastRefreshAtMs < COOLDOWN_MS || !mutex.tryLock()) return
        try {
            if (clockMs() - lastRefreshAtMs < COOLDOWN_MS) return
            lastRefreshAtMs = clockMs()
            coroutineScope {
                launch { refreshNetworkHosts(activeHost, headers, authEpoch) }
                launch { refreshAppVersion(activeHost, headers, authEpoch) }
            }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun refreshNetworkHosts(host: String, headers: Map<String, String>, authEpoch: Long?) {
        runCatching {
            val resp = probe(host, "system/network2", headers, authEpoch)
            if (!resp.isSuccessful) return
            val root = json.parseToJsonElement(resp.bodyText()).jsonObject
            if ((root.safeInt("code") ?: 200) != 200) return
            val discovered = root.safeObject("results")?.safeArray("api").orEmpty().flatMap { group ->
                (group as? JsonArray).orEmpty().mapNotNull { entry ->
                    (entry as? JsonPrimitive)?.content?.trim()?.lowercase()?.takeIf(CopyAppProtocol::isValidDiscoveredHost)
                }
            }.distinct()
            if (discovered.isNotEmpty()) dynamicHosts = discovered
        }.onFailure { if (it is CancellationException) throw it }
    }

    private suspend fun refreshAppVersion(host: String, headers: Map<String, String>, authEpoch: Long?) {
        runCatching {
            val resp = probe(host, "system/appVersion/last", headers, authEpoch)
            if (!resp.isSuccessful) return
            val root = json.parseToJsonElement(resp.bodyText()).jsonObject
            if ((root.safeInt("code") ?: 200) != 200) return
            val res = root.safeObject("results")
            val candidate = res?.safeObject("android")?.safeString("version")?.takeIf { it.isNotBlank() }
                ?: res?.safeString("version")?.takeIf { it.isNotBlank() }
            if (candidate != null) appVersion = candidate
        }.onFailure { if (it is CancellationException) throw it }
    }

    private suspend fun probe(host: String, path: String, headers: Map<String, String>, authEpoch: Long?) =
        httpClient.execute(
            SiteHttpRequest(
                url = "https://$host/api/v3/$path?platform=3",
                siteId = SiteId.COPYNOVEL,
                kind = SiteRequestKind.API,
                headers = headers,
                allowCache = authEpoch == null,
                authEpoch = authEpoch,
                timeoutMs = PROBE_TIMEOUT_MS,
            ),
        )

    private companion object {
        private const val COOLDOWN_MS = 10 * 60 * 1_000L
        private const val PROBE_TIMEOUT_MS = 4_000L
    }
}
