@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.middleEllipsis
import com.raven.app.feature.settings.SettingsSecondaryButton
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun LanPairingCode(
    uiState: LanSyncUiState,
    onRegeneratePin: () -> Unit,
    colors: RavenExtendedColors,
    onOpen: (LanSyncDialog) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "一次性配对码",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                )
                Text(
                    text = if (uiState.pairingPin.isNotEmpty()) "在另一台设备上输入这 6 位数字" else "生成新配对码后即可配对",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
            RavenStatusPill(
                text = if (uiState.pairingPin.isNotEmpty()) "可配对" else "暂无配对码",
                tone = if (uiState.pairingPin.isNotEmpty()) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
            )
        }

        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RavenShapes.CardShape)
                .background(colors.surface2)
                .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = formatPinDisplay(uiState.pairingPin),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 3.sp,
                ),
                color = colors.crimson,
                modifier = Modifier.align(Alignment.CenterVertically).testTag("lan_sync_pin_text"),
            )
            SettingsSecondaryButton(
                text = if (uiState.pairingPin.isEmpty()) "生成" else "刷新",
                icon = RavenIcons.Outlined.Refresh,
                onClick = onRegeneratePin,
                enabled = uiState.listeningPort > 0,
                modifier = Modifier.testTag("lan_sync_rotate_pin_button"),
            )
        }

        if (uiState.pairingQrUri != null) {
            SettingsSecondaryButton(
                text = "显示配对二维码",
                icon = RavenIcons.Outlined.QrCode2,
                onClick = { onOpen(LanSyncDialog.QR_DISPLAY) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lan_sync_show_qr_button"),
            )
        }
    }
}

@Composable
internal fun LanLocalHostSection(
    uiState: LanSyncUiState,
    onToggleDiscoverable: (Boolean) -> Unit,
    onRegeneratePin: () -> Unit,
    colors: RavenExtendedColors,
    onOpen: (LanSyncDialog) -> Unit,
) {
    val endpointSummary = when {
        uiState.isStarting -> "正在启动同步服务…"
        uiState.listeningPort <= 0 -> "服务未启动"
        uiState.localAddresses.isEmpty() -> "端口 ${uiState.listeningPort} · 未检测到局域网 Wi-Fi IP"
        else -> uiState.localAddresses.joinToString(" / ") { "$it:${uiState.listeningPort}" }
    }

    RavenGroupedSection(
        title = "本机发现与配对码",
        footer = "配对码可用一次，5 分钟后过期。已信任设备可直接同步。",
    ) {
        RavenGroupedSwitchRow(
            title = "允许附近渡鸦设备发现我",
            subtitle = if (uiState.isDiscoverable) {
                "已开启 mDNS + 局域网广播双通道"
            } else {
                "已隐藏发现信标（仍可通过本机 IP 接收连接）"
            },
            icon = RavenIcons.Outlined.WifiTethering,
            checked = uiState.isDiscoverable,
            onCheckedChange = onToggleDiscoverable,
            modifier = Modifier.testTag("lan_sync_discoverable_switch"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "本机名称",
            subtitle = "指纹 ${uiState.localFingerprint.ifBlank { "--" }} · 点击修改",
            value = uiState.localDeviceName,
            icon = RavenIcons.Outlined.Edit,
            showChevron = true,
            onClick = { onOpen(LanSyncDialog.RENAME) },
            modifier = Modifier.testTag("lan_sync_device_name_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "本机局域网地址",
            subtitle = middleEllipsis(endpointSummary, RAVEN_SUBTITLE_MIDDLE_ELLIPSIS_CHARS),
            icon = RavenIcons.Outlined.Devices,
            modifier = Modifier.testTag("lan_sync_endpoint_row"),
        )
        RavenGroupedDivider()
        LanPairingCode(uiState, onRegeneratePin, colors, onOpen)
    }
}

internal fun LazyListScope.syncModeSelector(uiState: LanSyncUiState, onSelectSyncMode: (LanSyncMode) -> Unit) {
    item(key = "section_sync_mode") {
        RavenGroupedSection(
            title = "同步方向",
            footer = uiState.selectedSyncMode.description,
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                LanSyncMode.entries.forEach { mode ->
                    val icon = when (mode) {
                        LanSyncMode.TWO_WAY -> RavenIcons.Outlined.Sync
                        LanSyncMode.PUSH -> RavenIcons.Outlined.Upload
                        LanSyncMode.PULL -> RavenIcons.Outlined.Download
                        LanSyncMode.MEDIA_TRANSFER -> RavenIcons.Outlined.Devices
                    }
                    RavenFilterChip(
                        label = mode.displayLabel,
                        selected = uiState.selectedSyncMode == mode,
                        leadingIcon = icon,
                        onClick = { onSelectSyncMode(mode) },
                        modifier = Modifier.testTag("lan_sync_mode_${mode.name.lowercase()}"),
                    )
                }
            }
        }
    }
}

internal fun formatPinDisplay(pin: String): String {
    val clean = pin.trim()
    return if (clean.length == 6) "${clean.substring(0, 3)} ${clean.substring(3)}" else clean.ifBlank { "------" }
}
