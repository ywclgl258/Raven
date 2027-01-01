package com.raven.app.core.network

import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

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
    val observedRotation: ObservedHostRotation? = null,
    val dohPresetTitle: String = DohPreset.OFF.title,
    val imageLoadStats: ImageLoadStatsSnapshot = ImageLoadStatsSnapshot(),
) {
    fun toDisplayText(): String = buildString {
        if (httpStatus == null) {
            append(errorMessage ?: if (isConnected) "网络已连接，尚未实测" else "网络离线，尚未实测")
        } else if (reachable) {
            append("实时连接正常 · HTTP $httpStatus · $latencyMs ms")
        } else {
            append("实时连接失败 · HTTP $httpStatus")
            if (!errorMessage.isNullOrBlank()) append("：$errorMessage")
        }
        append("\n目标站点：$siteName")
        targetHost?.let { append(" ($it)") }
        append("\n代理路由：$proxyDescription")
        append("\n最近节点：$lastPeer")
        append("\n网络状态：${if (isConnected) "已连接" else "未连接"} · ${if (isMetered) "计费网络" else "非计费网络"} · 路由纪元 #$routeEpoch")
        append("\n限速等待：$pacingWaitCount 次")
        append("\n媒体重定向缓存：${mediaRedirectLookups.hits} 次命中，${mediaRedirectLookups.misses} 次未命中")
        append("\n近 10 分钟图源均耗：${imageLoadStats.averageMs?.let { "$it ms" } ?: "暂无请求"}（${imageLoadStats.sampleCount} 次实网，${imageLoadStats.failureCount} 次失败）")
    }
}

/**
 * Runs live connectivity and proxy diagnostics and reads aggregate network counters for Settings.
 */
class NetworkDiagnostics(
    private val httpClient: HttpClientAdapter,
    private val networkMonitor: NetworkMonitor,
    private val proxySelector: SystemProxySelector,
    private val peerTracker: PeerTracker,
    private val hostPacer: HostPacer,
    private val mediaRedirectCache: MediaRedirectCache,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val rotationMonitor: SiteRotationMonitor? = null,
    private val dohDns: ConfigurableDohDns? = null,
    private val imageLoadStats: ImageLoadStats? = null,
    private val weightedSelector: MirrorLatencyWeightedSelector? = null,
) {
    constructor(
        httpClient: HttpClientAdapter,
        networkMonitor: NetworkMonitor,
        proxySelector: SystemProxySelector,
        peerTracker: PeerTracker,
        hostPacer: HostPacer,
        mediaRedirectCache: MediaRedirectCache,
        siteRegistry: SiteRegistry,
        clockMs: () -> Long = System::currentTimeMillis,
        rotationMonitor: SiteRotationMonitor? = null,
        dohDns: ConfigurableDohDns? = null,
        imageLoadStats: ImageLoadStats? = null,
        weightedSelector: MirrorLatencyWeightedSelector? = null,
    ) : this(
        httpClient = httpClient,
        networkMonitor = networkMonitor,
        proxySelector = proxySelector,
        peerTracker = peerTracker,
        hostPacer = hostPacer,
        mediaRedirectCache = mediaRedirectCache,
        siteRegistryProvider = { siteRegistry },
        clockMs = clockMs,
        rotationMonitor = rotationMonitor,
        dohDns = dohDns,
        imageLoadStats = imageLoadStats,
        weightedSelector = weightedSelector,
    )

    /**
     * Synchronous snapshot of the current connection and counters without issuing network traffic.
     */
    fun snapshot(siteId: SiteId? = null, targetUrl: String? = null): NetworkDiagnosticReport {
        val (plugin, url) = resolveTarget(siteId, targetUrl)
        return report(plugin, siteId, url, reachable = url != null && networkMonitor.isConnected.value)
    }

    /**
     * Performs a live non-cached probe against [siteId] (or explicit [probeUrl]) and returns
     * a complete [NetworkDiagnosticReport].
     */
    suspend fun diagnose(
        siteId: SiteId? = null,
        probeUrl: String? = null,
    ): NetworkDiagnosticReport {
        val (plugin, resolvedUrl) = resolveTarget(siteId, probeUrl)
        if (resolvedUrl == null) return report(plugin, siteId, null, reachable = false)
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

    suspend fun probeDoh(hostname: String, preset: DohPreset): DohProbeResult? =
        dohDns?.probe(hostname, preset)

    /**
     * Benchmarks every candidate mirror using the active proxy/DoH path and updates host weights.
     * Applies the fastest host to the router only if [MirrorLatencyWeightedSelector.currentRevision]
     * did not advance while probes were in flight.
     */
    suspend fun benchmarkCandidateMirrors(siteId: SiteId): MirrorBenchmarkResult? = coroutineScope {
        val plugin = siteRegistryProvider().get(siteId) ?: return@coroutineScope null
        val baseUrl = plugin.descriptor.baseUrl.takeIf { it.isNotBlank() } ?: return@coroutineScope null
        val candidates = plugin.hostRouter.candidateHosts()
        if (candidates.isEmpty()) return@coroutineScope null
        val startRevision = weightedSelector?.currentRevision() ?: 0L
        val results = candidates.map { host ->
            async {
                val targetUrl = HostRouter.rewriteUrl(baseUrl, host)
                val startMs = clockMs()
                val latencyMs = try {
                    val response = httpClient.execute(
                        SiteHttpRequest(
                            url = targetUrl,
                            siteId = siteId,
                            method = SiteHttpMethod.GET,
                            kind = SiteRequestKind.PROBE,
                            followRedirects = true,
                            allowCookies = false,
                            allowCache = false,
                            allowRetry = false,
                        ),
                    )
                    if (response.code in 200..399) (clockMs() - startMs).coerceAtLeast(1L) else null
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    null
                }
                val weight = weightedSelector?.recordProbe(host, latencyMs)
                    ?: if (latencyMs == null || latencyMs <= 0L) MirrorLatencyWeightedSelector.MIN_HOST_WEIGHT
                    else 1000.0 / latencyMs.toDouble()
                MirrorHostProbeResult(host = host, latencyMs = latencyMs, weight = weight)
            }
        }.awaitAll()

        val sorted = results.sortedWith(
            compareBy<MirrorHostProbeResult> { it.latencyMs == null }.thenBy { it.latencyMs ?: Long.MAX_VALUE },
        )
        val bestHost = sorted.firstOrNull { it.latencyMs != null }?.host
        val unchanged = weightedSelector == null || weightedSelector.currentRevision() == startRevision
        if (bestHost != null && unchanged) {
            val routeKey = httpClient.currentRouteKey(listOf(HostRouter.rewriteUrl(baseUrl, bestHost)))
            plugin.hostRouter.reportHostSuccess(bestHost, routeKey)
        }
        MirrorBenchmarkResult(
            siteId = siteId,
            results = sorted,
            selectedHost = bestHost.takeIf { unchanged },
            skippedDueToRevisionChange = !unchanged,
        )
    }

    private fun resolveTarget(siteId: SiteId?, explicitUrl: String?): Pair<SitePlugin?, String?> {
        val registry = siteRegistryProvider()
        val plugin = if (siteId == null) {
            registry.allPlugins().firstOrNull { it.descriptor.baseUrl.isNotBlank() }
        } else {
            registry.get(siteId)
        }
        val url = explicitUrl?.takeIf { it.isNotBlank() } ?: plugin?.descriptor?.baseUrl?.takeIf { it.isNotBlank() }
        return plugin to url
    }

    private fun report(
        plugin: SitePlugin?,
        siteId: SiteId?,
        url: String?,
        reachable: Boolean,
        httpStatus: Int? = null,
        latencyMs: Long = 0L,
        errorMessage: String? = null,
    ): NetworkDiagnosticReport {
        val address = url?.toHttpUrlOrNull()
        val resolvedSiteId = plugin?.id ?: siteId
        return NetworkDiagnosticReport(
            siteId = resolvedSiteId,
            siteName = plugin?.descriptor?.displayName ?: resolvedSiteId?.value ?: if (url == null) "未指定目标" else "默认网络",
            targetHost = address?.host,
            reachable = reachable,
            httpStatus = httpStatus,
            latencyMs = latencyMs,
            proxyDescription = when {
                url == null -> "无目标，未查询代理"
                address == null -> "系统代理设置不可用"
                else -> networkMonitor.copyNetwork.description(resolvedSiteId, address)
                    ?: proxySelector.describeOrError(address.toUri())
            },
            lastPeer = peerTracker.lastPeer,
            routeEpoch = networkMonitor.routeEpoch.value,
            isMetered = networkMonitor.isMetered.value,
            isConnected = networkMonitor.isConnected.value,
            pacingWaitCount = hostPacer.waitCount,
            mediaRedirectLookups = mediaRedirectCache.lookupStats(),
            errorMessage = if (url == null) "未找到可供诊断的目标站点地址" else errorMessage,
            observedRotation = resolvedSiteId?.let { rotationMonitor?.rotationFor(it) },
            dohPresetTitle = dohDns?.preset?.value?.title ?: DohPreset.OFF.title,
            imageLoadStats = imageLoadStats?.snapshot() ?: ImageLoadStatsSnapshot(),
        )
    }

    private fun probeErrorLabel(error: Throwable): String = when (classifyFailure(error).diagnostic) {
        ProbeFailure.DNS -> "DNS 解析失败"
        ProbeFailure.SSL -> "TLS 安全连接失败"
        ProbeFailure.TIMEOUT -> "连接超时"
        ProbeFailure.OTHER -> "探针请求失败"
    }
}
