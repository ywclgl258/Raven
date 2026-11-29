package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteRegistry
import java.net.URI
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException

/**
 * Structured live network & proxy diagnostic snapshot surfaced in Settings.
 */
data class NetworkDiagnosticReport(
    val siteId: SiteId?,
    val siteName: String,
    val targetHost: String?,
    val reachable: Boolean,
    val httpStatus: Int?,
    val latencyMs: Long,
    val proxyDescription: String,
    val lastPeer: String,
    val routeEpoch: Long,
    val isMetered: Boolean,
    val isConnected: Boolean,
    val pacingWaitCount: Long,
    val mediaRedirectLookups: MediaRedirectCache.LookupStats,
    val errorMessage: String? = null,
) {
    fun toDisplayText(): String = buildString {
        if (reachable) {
            append("实时连接正常 · HTTP ${httpStatus ?: 200} · ${latencyMs} ms")
        } else {
            append("实时连接失败")
            if (httpStatus != null) append(" · HTTP $httpStatus")
            if (!errorMessage.isNullOrBlank()) append("：$errorMessage")
        }
        append("\n目标站点：$siteName")
        targetHost?.let { append(" ($it)") }
        append("\n代理路由：$proxyDescription")
        append("\n最近节点：$lastPeer")
        append("\n网络状态：${if (isConnected) "已连接" else "未连接"} · ${if (isMetered) "计费网络" else "非计费网络"} · 路由纪元 #$routeEpoch")
        append("\n限速等待：$pacingWaitCount 次")
        append("\n媒体重定向缓存：${mediaRedirectLookups.hits} 次命中，${mediaRedirectLookups.misses} 次未命中")
    }
}

/**
 * Runs live connectivity and proxy diagnostics and reads aggregate network counters for Settings.
 */
class NetworkDiagnostics(
    private val httpClient: SiteHttpClient,
    private val networkMonitor: NetworkMonitor,
    private val proxySelector: SystemProxySelector,
    private val peerTracker: PeerTracker,
    private val hostPacer: HostPacer,
    private val mediaRedirectCache: MediaRedirectCache,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    constructor(
        httpClient: SiteHttpClient,
        networkMonitor: NetworkMonitor,
        proxySelector: SystemProxySelector,
        peerTracker: PeerTracker,
        hostPacer: HostPacer,
        mediaRedirectCache: MediaRedirectCache,
        siteRegistry: SiteRegistry,
        clockMs: () -> Long = System::currentTimeMillis,
    ) : this(
        httpClient = httpClient,
        networkMonitor = networkMonitor,
        proxySelector = proxySelector,
        peerTracker = peerTracker,
        hostPacer = hostPacer,
        mediaRedirectCache = mediaRedirectCache,
        siteRegistryProvider = { siteRegistry },
        clockMs = clockMs,
    )

    /**
     * Synchronous snapshot of the current connection and counters without issuing network traffic.
     */
    fun snapshot(siteId: SiteId? = null, targetUrl: String? = null): NetworkDiagnosticReport {
        val registry = siteRegistryProvider()
        val plugin = siteId?.let { registry.get(it) } ?: registry.allPlugins().firstOrNull()
        val resolvedUrl = targetUrl?.takeIf { it.isNotBlank() }
            ?: plugin?.descriptor?.baseUrl?.takeIf { it.isNotBlank() }
            ?: "https://example.com"
        return report(plugin, siteId, resolvedUrl, reachable = networkMonitor.isConnected.value)
    }

    /**
     * Performs a live non-cached probe against [siteId] (or explicit [probeUrl]) and returns
     * a complete [NetworkDiagnosticReport].
     */
    suspend fun diagnose(
        siteId: SiteId? = null,
        probeUrl: String? = null,
    ): NetworkDiagnosticReport {
        val registry = siteRegistryProvider()
        val plugin = siteId?.let { registry.get(it) } ?: registry.allPlugins().firstOrNull()
        val resolvedUrl = probeUrl?.takeIf { it.isNotBlank() }
            ?: plugin?.descriptor?.baseUrl?.takeIf { it.isNotBlank() }
            ?: return snapshot(siteId, probeUrl).copy(
                reachable = false,
                errorMessage = "未找到可供诊断的目标站点地址",
            )
        val resolvedSiteId = plugin?.id ?: siteId

        val startMs = clockMs()
        return try {
            val response = httpClient.execute(
                SiteHttpRequest(
                    url = resolvedUrl,
                    siteId = resolvedSiteId,
                    method = SiteHttpMethod.GET,
                    kind = SiteRequestKind.PROBE,
                    followRedirects = true,
                    allowCookies = false,
                    allowCache = false,
                    allowRetry = false,
                ),
            )
            report(
                plugin = plugin,
                siteId = siteId,
                url = resolvedUrl,
                reachable = response.code in 200..399,
                httpStatus = response.code,
                latencyMs = (clockMs() - startMs).coerceAtLeast(0L),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            report(
                plugin = plugin,
                siteId = siteId,
                url = resolvedUrl,
                reachable = false,
                latencyMs = (clockMs() - startMs).coerceAtLeast(0L),
                errorMessage = probeErrorLabel(error),
            )
        }
    }

    private fun report(
        plugin: SitePlugin?,
        siteId: SiteId?,
        url: String,
        reachable: Boolean,
        httpStatus: Int? = null,
        latencyMs: Long = 0L,
        errorMessage: String? = null,
    ): NetworkDiagnosticReport {
        val uri = runCatching { URI(url) }.getOrNull()
        val resolvedSiteId = plugin?.id ?: siteId
        return NetworkDiagnosticReport(
            siteId = resolvedSiteId,
            siteName = plugin?.descriptor?.displayName ?: resolvedSiteId?.value ?: "默认网络",
            targetHost = uri?.host,
            reachable = reachable,
            httpStatus = httpStatus,
            latencyMs = latencyMs,
            proxyDescription = uri?.let(proxySelector::describeOrError) ?: "系统代理设置不可用",
            lastPeer = peerTracker.lastPeer,
            routeEpoch = networkMonitor.routeEpoch.value,
            isMetered = networkMonitor.isMetered.value,
            isConnected = networkMonitor.isConnected.value,
            pacingWaitCount = hostPacer.waitCount,
            mediaRedirectLookups = mediaRedirectCache.lookupStats(),
            errorMessage = errorMessage,
        )
    }

    private fun probeErrorLabel(error: Throwable): String {
        for (cause in generateSequence(error) { it.cause }.take(8)) {
            when (cause) {
                is UnknownHostException -> return "DNS 解析失败"
                is SSLException -> return "TLS 安全连接失败"
                is SocketTimeoutException -> return "连接超时"
            }
        }
        return "探针请求失败"
    }
}
