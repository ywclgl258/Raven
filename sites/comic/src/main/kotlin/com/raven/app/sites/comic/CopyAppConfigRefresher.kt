package com.raven.app.sites.comic

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safePrimitiveContent

/** Lazy dynamic CopyManga line/version discovery with its own refresh cooldown. */
internal class CopyAppConfigRefresher(
    private val httpClient: HttpClientAdapter,
    private val json: Json,
    private val clockMs: () -> Long,
) {
    private val configMutex = Mutex()

    @Volatile
    private var dynamicCopyHosts: List<String> = emptyList()

    @Volatile
    private var appVersion: String = CopyHotApiSupport.DEFAULT_COPY_APP_VERSION

    @Volatile
    private var lastConfigRefreshAtMs: Long = 0L

    val hosts: List<String> get() = dynamicCopyHosts

    val version: String get() = appVersion

    suspend fun maybeRefresh(
        activeHost: String,
        headers: Map<String, String>,
        authEpoch: Long? = null,
    ) {
        val now = clockMs()
        if (now - lastConfigRefreshAtMs < CONFIG_REFRESH_COOLDOWN_MS) return
        if (!configMutex.tryLock()) return
        try {
            if (clockMs() - lastConfigRefreshAtMs < CONFIG_REFRESH_COOLDOWN_MS) return
            lastConfigRefreshAtMs = clockMs()

            coroutineScope {
                launch {
                    runCatching {
                        val netResp = httpClient.execute(
                            SiteHttpRequest(
                                url = "https://$activeHost/api/v3/system/network2?platform=3",
                                siteId = SiteId.MANGACOPY,
                                kind = SiteRequestKind.API,
                                headers = headers,
                                allowCache = authEpoch == null,
                                authEpoch = authEpoch,
                                timeoutMs = CONFIG_PROBE_TIMEOUT_MS,
                            ),
                        )
                        if (netResp.isSuccessful) {
                            val root = json.parseToJsonElement(netResp.bodyText()).jsonObject
                            if ((root.safeInt("code") ?: 200) == 200) {
                                val apiRoutes = root.safeObject("results")?.safeArray("api").orEmpty()
                                val discovered = buildList {
                                    apiRoutes.forEach { routeGroup ->
                                        (routeGroup as? JsonArray).orEmpty().forEach { entry ->
                                            val host = entry.safePrimitiveContent()?.trim()?.lowercase().orEmpty()
                                            if (isValidDiscoveredHost(host) && host !in this) {
                                                add(host)
                                            }
                                        }
                                    }
                                }
                                if (discovered.isNotEmpty()) {
                                    dynamicCopyHosts = discovered
                                }
                            }
                        }
                    }.onFailure { if (it is CancellationException) throw it }
                }
                launch {
                    runCatching {
                        val verResp = httpClient.execute(
                            SiteHttpRequest(
                                url = "https://$activeHost/api/v3/system/appVersion/last?platform=3",
                                siteId = SiteId.MANGACOPY,
                                kind = SiteRequestKind.API,
                                headers = headers,
                                allowCache = authEpoch == null,
                                authEpoch = authEpoch,
                                timeoutMs = CONFIG_PROBE_TIMEOUT_MS,
                            ),
                        )
                        if (verResp.isSuccessful) {
                            val root = json.parseToJsonElement(verResp.bodyText()).jsonObject
                            if ((root.safeInt("code") ?: 200) == 200) {
                                val results = root.safeObject("results")
                                val candidate = results?.safeObject("android")?.safeString("version")
                                    ?.takeIf { it.isNotBlank() }
                                    ?: results?.safeString("version")?.takeIf { it.isNotBlank() }
                                if (candidate != null) {
                                    appVersion = candidate
                                }
                            }
                        }
                    }.onFailure { if (it is CancellationException) throw it }
                }
            }
        } finally {
            configMutex.unlock()
        }
    }

    private fun isValidDiscoveredHost(host: String): Boolean {
        if (host.isEmpty() || host.length > 253) return false
        if (!DISCOVERED_HOSTNAME_REGEX.matches(host)) return false
        if (IPV4_HOST_REGEX.matches(host)) return false
        return true
    }

    private companion object {
        private val DISCOVERED_HOSTNAME_REGEX =
            Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")
        private val IPV4_HOST_REGEX = Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$")
        private const val CONFIG_REFRESH_COOLDOWN_MS = 10 * 60 * 1_000L
        private const val CONFIG_PROBE_TIMEOUT_MS = 4_000L
    }
}
