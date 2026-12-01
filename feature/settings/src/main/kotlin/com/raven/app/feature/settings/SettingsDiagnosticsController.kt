package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.NetworkDiagnostics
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
) {
    private var diagnosticJob: Job? = null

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
                    ),
                )
            }
        }
    }

    fun runLiveNetworkDiagnostics(targetSiteId: SiteId) {
        diagnosticJob?.cancel()
        diagnosticJob = scope.launch {
            auxState.update {
                it.copy(diagnostics = it.diagnostics.copy(selectedSiteId = targetSiteId, isProbing = true))
            }
            val (report, hostDiag) = withContext(dispatchers.io) {
                val report = networkDiagnostics.diagnose(siteId = targetSiteId)
                val host = runCatching { siteRegistry.get(targetSiteId)?.hostRouter?.diagnostics() }.getOrNull()
                report to host
            }
            auxState.update {
                it.copy(
                    diagnostics = NetworkDiagnosticsUiState(
                        selectedSiteId = targetSiteId,
                        report = report,
                        hostDiagnostics = hostDiag,
                        isProbing = false,
                    ),
                )
            }
        }
    }

    fun resetMirrorLease(siteId: SiteId) {
        scope.launch {
            val plugin = siteRegistry.get(siteId)
            val hostDiag = withContext(dispatchers.io) {
                plugin?.hostRouter?.resetLease()
                runCatching { plugin?.hostRouter?.diagnostics() }.getOrNull()
            }
            val siteName = plugin?.descriptor?.displayName ?: siteId.value
            auxState.update {
                it.copy(
                    diagnostics = it.diagnostics.copy(selectedSiteId = siteId, hostDiagnostics = hostDiag),
                    feedbackMessage = "已重置 $siteName 镜像租约与冷却状态",
                )
            }
        }
    }
}
