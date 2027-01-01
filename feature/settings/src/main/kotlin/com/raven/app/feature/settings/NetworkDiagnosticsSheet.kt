@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSheetCancelAction
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.DohPreset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetworkDiagnosticsSheet(
    state: NetworkDiagnosticsUiState,
    sites: List<SiteDescriptor>,
    fallbackSiteId: SiteId,
    onSelectSite: (SiteId) -> Unit,
    onRunProbe: (SiteId) -> Unit,
    onResetMirrorLease: (SiteId) -> Unit,
    onDismiss: () -> Unit,
    onSelectDohPreset: (DohPreset) -> Unit = {},
    onRunDohProbe: (SiteId) -> Unit = {},
    onBenchmarkMirrors: (SiteId) -> Unit = {},
) {
    val selectedId = state.selectedSiteId ?: fallbackSiteId
    val selectedDescriptor = sites.firstOrNull { it.id == selectedId }
    val report = state.report

    LaunchedEffect(selectedId) {
        if (report == null || report.siteId != selectedId) {
            onSelectSite(selectedId)
        }
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        presentation = com.raven.app.core.designsystem.component.RavenSheetPresentation.Center,
        detent = com.raven.app.core.designsystem.component.RavenSheetDetent.Large,
        title = "网络与代理诊断",
        subtitle = "实时检测系统代理、IPv4 优先 DNS、TLS 证书与站点连通性",
        leadingAction = {
            RavenSheetCancelAction(onClick = onDismiss, text = "关闭")
        },
        trailingAction = {
            RavenSheetDoneAction(
                text = if (state.isProbing) "正在实测…" else "运行探针",
                onClick = { onRunProbe(selectedId) },
                enabled = !state.isProbing,
                loading = state.isProbing,
                modifier = Modifier.testTag("settings_diagnostics_run_button"),
            )
        },
        modifier = Modifier.testTag("settings_diagnostics_sheet"),
    ) {
        RavenSheetContentColumn(spacing = 14.dp) {
            if (sites.isNotEmpty()) {
                RavenFilterChipRow(
                    items = sites,
                    selectedItem = selectedDescriptor,
                    labelProvider = { it.shortName },
                    keyProvider = { it.id.value },
                    onItemSelected = { descriptor -> onSelectSite(descriptor.id) },
                    contentPadding = PaddingValues(horizontal = 0.dp),
                )
            }

            NetworkDiagnosticSummary(state, report)

            RavenGroupedSection(title = "加密 DNS (DoH)") {
                RavenFilterChipRow(
                    items = DohPreset.entries,
                    selectedItem = state.dohPreset,
                    labelProvider = { it.title },
                    keyProvider = { it.key },
                    onItemSelected = onSelectDohPreset,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                )
                val probe = state.dohProbeResult
                if (probe != null) {
                    val valueText = if (probe.error != null) "失败" else "${probe.latencyMs} ms"
                    val detailText = if (probe.error != null) {
                        "${probe.preset.title} · ${probe.hostname}：${probe.error}"
                    } else {
                        "${probe.preset.title} · ${probe.hostname} → ${probe.addresses.joinToString(", ")}"
                    }
                    RavenGroupedRow(
                        title = "DNS 测速结果",
                        subtitle = detailText,
                        value = valueText,
                        modifier = Modifier.testTag("settings_doh_probe_result"),
                    )
                }
            }

            SettingsSecondaryButton(
                text = if (state.isProbingDoh) "正在测速 DNS…" else "测速当前 DNS",
                enabled = !state.isProbingDoh,
                onClick = { onRunDohProbe(selectedId) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_diagnostics_doh_probe_button"),
            )

            val hostDiag = state.hostDiagnostics
            HostDiagnosticSummary(state)

            if (hostDiag != null && hostDiag.candidateHosts.size > 1) {
                SettingsSecondaryButton(
                    text = if (state.isBenchmarkingMirrors) "正在测速镜像…" else "一键测速并优选镜像",
                    enabled = !state.isBenchmarkingMirrors,
                    onClick = { onBenchmarkMirrors(selectedId) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_diagnostics_benchmark_mirrors_button"),
                )
                SettingsSecondaryButton(
                    text = "重置镜像租约",
                    onClick = { onResetMirrorLease(selectedId) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_diagnostics_reset_lease_button"),
                )
            }
        }
    }
}
