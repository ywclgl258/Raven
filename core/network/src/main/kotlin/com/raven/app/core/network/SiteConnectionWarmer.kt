package com.raven.app.core.network

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CopyAppProtocol
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Warms DNS records in [Ipv4FirstDns] and optionally pre-establishes pooled TLS / HTTP/2 sockets
 * on [probeClient] (zero cookies, zero redirects, zero `HostPacer` slot consumption).
 *
 * Strictly honors privacy boundaries: callers skip incognito/hidden sites, and auth-gated sites
 * (`requiresAuthGate == true`) are never probed unauthenticated.
 */
class SiteConnectionWarmer(
    private val dns: Dns,
    private val probeClient: OkHttpClient,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val dispatchers: AppDispatchers,
    private val networkMonitor: NetworkMonitor? = null,
    private val clockMs: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos) },
) {
    private val preconnectedAtMs = ConcurrentHashMap<String, Long>()

    /** Clears TLS preconnect cooldowns when the active network or proxy route changes. */
    fun invalidateAll() {
        preconnectedAtMs.clear()
    }

    /** Warms DNS and (optionally) pooled TLS sockets for [siteId]'s primary and API hosts. */
    suspend fun warmSite(siteId: SiteId, preconnectPrimary: Boolean = true) {
        if (!siteId.isLive) return
        if (networkMonitor?.copyDirectEnabled?.value == true && CopyAppProtocol.supportsDirectRouting(siteId)) return
        val descriptor = siteRegistryProvider().get(siteId)?.descriptor
        if (descriptor != null) {
            if (descriptor.networkProfile.requiresAuthGate) return
            val primaryHosts = buildList {
                normalizeHost(descriptor.defaultHost)?.let(::add)
                descriptor.networkProfile.apiHosts.firstNotNullOfOrNull(::normalizeHost)?.let { api ->
                    if (api !in this) add(api)
                }
            }
            val dnsHosts = buildList {
                addAll(primaryHosts)
                descriptor.networkProfile.mediaDomains.forEach { domain ->
                    if (size < MAX_SITE_WARM_HOSTS) {
                        normalizeHost(domain)?.takeIf { it !in this }?.let(::add)
                    }
                }
            }
            coroutineScope {
                val dnsJobs = dnsHosts.map { host ->
                    async(dispatchers.io) { lookupQuietly(host) }
                }
                if (preconnectPrimary) {
                    primaryHosts.map { host ->
                        async(dispatchers.io) { preconnectHost(host) }
                    }.awaitAll()
                }
                dnsJobs.awaitAll()
            }
            return
        }

        // Cold-start fallback before SiteBootstrap installs the site-base DEX.
        val manifestHost = siteId.manifestPreconnectHost?.let(::normalizeHost) ?: return
        withContext(dispatchers.io) {
            if (preconnectPrimary) {
                preconnectHost(manifestHost)
            } else {
                lookupQuietly(manifestHost)
            }
        }
    }

    /** Pre-resolves DNS for the top visible candidate sites shown in the Site Switcher. */
    suspend fun warmCandidateSites(
        descriptors: List<SiteDescriptor>,
        activeSiteId: SiteId?,
        maxSites: Int = DEFAULT_CANDIDATE_SITE_COUNT,
    ) {
        val hosts = buildList {
            for (descriptor in descriptors) {
                if (networkMonitor?.copyDirectEnabled?.value == true && CopyAppProtocol.supportsDirectRouting(descriptor.id)) continue
                if (descriptor.id == activeSiteId || descriptor.networkProfile.requiresAuthGate) continue
                val host = normalizeHost(descriptor.defaultHost) ?: continue
                if (host !in this) add(host)
                descriptor.networkProfile.apiHosts.firstNotNullOfOrNull(::normalizeHost)?.let { api ->
                    if (api !in this) add(api)
                }
                if (size >= maxSites * 2) break
            }
        }.take(MAX_CANDIDATE_DNS_HOSTS)
        if (hosts.isEmpty()) return
        coroutineScope {
            hosts.map { host ->
                async(dispatchers.io) { lookupQuietly(host) }
            }.awaitAll()
        }
    }

    internal suspend fun preconnectHost(rawHost: String) {
        val host = normalizeHost(rawHost) ?: return
        lookupQuietly(host)
        val now = clockMs()
        val previous = preconnectedAtMs[host]
        if (previous != null && now - previous < PRECONNECT_COOLDOWN_MS) return
        preconnectedAtMs[host] = now

        val request = Request.Builder()
            .url("https://$host/favicon.ico")
            .head()
            .build()
        try {
            awaitHeadProbe(request)
        } catch (ce: CancellationException) {
            preconnectedAtMs.remove(host, now)
            throw ce
        } catch (ioe: IOException) {
            preconnectedAtMs.remove(host, now)
            RavenLog.i(TAG, "Preconnect skipped for host (${ioe.javaClass.simpleName})")
        }
    }

    private fun lookupQuietly(host: String) {
        try {
            dns.lookup(host)
        } catch (error: Exception) {
            RavenLog.i(TAG, "DNS warmup miss (${error.javaClass.simpleName})")
        }
    }

    private suspend fun awaitHeadProbe(request: Request) = suspendCancellableCoroutine { continuation ->
        val call = probeClient.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resume(Unit)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                response.close()
                if (continuation.isActive) {
                    continuation.resume(Unit)
                }
            }
        })
    }

    companion object {
        private const val TAG = "RavenWarmup"
        private val startNanos = System.nanoTime()

        const val PRECONNECT_COOLDOWN_MS: Long = 90_000L
        const val DEFAULT_CANDIDATE_SITE_COUNT: Int = 4
        private const val MAX_SITE_WARM_HOSTS: Int = 4
        private const val MAX_CANDIDATE_DNS_HOSTS: Int = 6

        internal fun normalizeHost(raw: String?): String? {
            val cleaned = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (cleaned.isEmpty() || '*' in cleaned || '/' in cleaned || ':' in cleaned) return null
            if (!cleaned.contains('.')) return null
            return cleaned
        }
    }
}
