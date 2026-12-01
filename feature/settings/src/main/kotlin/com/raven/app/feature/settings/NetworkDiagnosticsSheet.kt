@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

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
        modifier = Modifier.testTag("settings_diagnostics_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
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

            val hostDiag = state.hostDiagnostics
            HostDiagnosticSummary(state)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hostDiag != null && hostDiag.candidateHosts.size > 1) {
                    SettingsSecondaryButton(
                        text = "重置镜像租约",
                        onClick = { onResetMirrorLease(selectedId) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_diagnostics_reset_lease_button"),
                    )
                }
                SettingsPrimaryButton(
                    text = if (state.isProbing) "正在实测…" else "运行连通探针",
                    icon = RavenIcons.Outlined.Refresh,
                    loading = state.isProbing,
                    onClick = { onRunProbe(selectedId) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_diagnostics_run_button"),
                )
            }
        }
    }
}
