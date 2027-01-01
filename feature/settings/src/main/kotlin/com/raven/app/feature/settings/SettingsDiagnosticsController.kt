package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.ConfigurableDohDns
import com.raven.app.core.network.DohPreset
import com.raven.app.core.network.MirrorLatencyWeightedSelector
import com.raven.app.core.network.NetworkDiagnostics
import com.raven.app.core.network.SiteRotationMonitor
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SettingsDiagnosticsController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val auxState: MutableStateFlow<SettingsAuxState>,
    private val siteRegistry: SiteRegistry,
    private val networkDiagnostics: NetworkDiagnostics,
    private val dohDns: ConfigurableDohDns? = null,
    private val rotationMonitor: SiteRotationMonitor? = null,
    private val weightedSelector: MirrorLatencyWeightedSelector? = null,
) {
    private var diagnosticJob: Job? = null
    private var dohProbeJob: Job? = null
    private var benchmarkJob: Job? = null

    private fun currentDohPreset(): DohPreset = dohDns?.preset?.value ?: DohPreset.OFF

    fun prepareDiagnosticsSnapshot(targetSiteId: SiteId) {
        scope.launch {
            val (snapshot, hostDiag) = withContext(dispatchers.io) {
                val report = networkDiagnostics.snapshot(siteId = targetSiteId)
                val routerDiag = runCatching { siteRegistry.get(targetSiteId)?.hostRouter?.diagnostics() }.getOrNull()
                report to routerDiag
            }
            auxState.update {
                it.copy(
                    diagnostics = it.diagnostics.copy(
                        selectedSiteId = targetSiteId,
                        report = snapshot,
                        hostDiagnostics = hostDiag,
                        dohPreset = currentDohPreset(),
                    ),
                )
            }
        }
    }

    fun runLiveNetworkDiagnostics(targetSiteId: SiteId) {
        diagnosticJob?.cancel()
        diagnosticJob = scope.launch {
            auxState.update {
                it.copy(
                    diagnostics = it.diagnostics.copy(
                        selectedSiteId = targetSiteId,
                        isProbing = true,
                        dohPreset = currentDohPreset(),
                    ),
                )
            }
            val (report, hostDiag) = withContext(dispatchers.io) {
                val report = networkDiagnostics.diagnose(siteId = targetSiteId)
                val host = runCatching { siteRegistry.get(targetSiteId)?.hostRouter?.diagnostics() }.getOrNull()
                report to host
            }
            auxState.update {
                it.copy(
                    diagnostics = it.diagnostics.copy(
                        selectedSiteId = targetSiteId,
                        report = report,
                        hostDiagnostics = hostDiag,
                        isProbing = false,
                        dohPreset = currentDohPreset(),
                    ),
                )
            }
        }
    }

    fun selectDohPreset(preset: DohPreset) {
        scope.launch {
            withContext(dispatchers.io) {
                weightedSelector?.bumpSelectionRevision()
                dohDns?.setPreset(preset)
            }
            auxState.update {
                it.copy(
                    diagnostics = it.diagnostics.copy(
                        dohPreset = preset,
                        dohProbeResult = null,
                        mirrorBenchmark = null,
                    ),
                ).withFeedback("已切换 DNS 预设：${preset.title}")
            }
            auxState.value.diagnostics.selectedSiteId?.let(::prepareDiagnosticsSnapshot)
        }
    }

    fun runDohProbe(siteId: SiteId) {
        val host = siteRegistry.get(siteId)?.descriptor?.defaultHost?.takeIf { it.isNotBlank() } ?: return
        val preset = currentDohPreset()
        dohProbeJob?.cancel()
        dohProbeJob = scope.launch {
            auxState.update {
                it.copy(diagnostics = it.diagnostics.copy(isProbingDoh = true, dohPreset = preset))
            }
            val result = withContext(dispatchers.io) {
                networkDiagnostics.probeDoh(host, preset)
            }
            auxState.update {
                it.copy(
                    diagnostics = it.diagnostics.copy(
                        dohProbeResult = result,
                        isProbingDoh = false,
                    ),
                )
            }
        }
    }

    fun runMirrorBenchmark(siteId: SiteId) {
        benchmarkJob?.cancel()
        benchmarkJob = scope.launch {
            auxState.update {
                it.copy(diagnostics = it.diagnostics.copy(isBenchmarkingMirrors = true, selectedSiteId = siteId))
            }
            val (benchmark, hostDiag, snapshot) = withContext(dispatchers.io) {
                val result = networkDiagnostics.benchmarkCandidateMirrors(siteId)
                val host = runCatching { siteRegistry.get(siteId)?.hostRouter?.diagnostics() }.getOrNull()
                val report = networkDiagnostics.snapshot(siteId = siteId)
                Triple(result, host, report)
            }
            val message = when {
                benchmark == null -> "当前站点暂无可测速镜像"
                benchmark.skippedDueToRevisionChange -> "测速期间检测到手动变更，已保留手动选择"
                benchmark.selectedHost != null -> "测速完成，已切换至最快镜像 ${benchmark.selectedHost}"
                else -> "所有镜像均不可达，请检查网络或代理设置"
            }
            auxState.update {
                it.copy(
                    diagnostics = it.diagnostics.copy(
                        selectedSiteId = siteId,
                        isBenchmarkingMirrors = false,
                        mirrorBenchmark = benchmark,
                        hostDiagnostics = hostDiag,
                        report = snapshot,
                    ),
                ).withFeedback(message)
            }
        }
    }

    fun resetMirrorLease(siteId: SiteId) {
        scope.launch {
            val plugin = siteRegistry.get(siteId)
            val hostDiag = withContext(dispatchers.io) {
                weightedSelector?.bumpSelectionRevision()
                rotationMonitor?.clear(siteId)
                plugin?.hostRouter?.resetLease()
                runCatching { plugin?.hostRouter?.diagnostics() }.getOrNull()
            }
            val siteName = plugin?.descriptor?.displayName ?: siteId.value
            val refreshedReport = withContext(dispatchers.io) { networkDiagnostics.snapshot(siteId = siteId) }
            auxState.update {
                it.copy(
                    diagnostics = it.diagnostics.copy(
                        selectedSiteId = siteId,
                        report = refreshedReport,
                        hostDiagnostics = hostDiag,
                        mirrorBenchmark = null,
                    ),
                ).withFeedback("已重置 $siteName 镜像租约与冷却状态")
            }
        }
    }
}
