package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.cast.LanCastDevice

@Composable
internal fun PlayerCastDevices(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onScanDevices: () -> Unit,
    onCastToDevice: (LanCastDevice) -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "DLNA 设备列表") {
        RavenGroupedRow(
            title = if (uiState.isScanningCast) "正在扫描局域网设备…" else "重新扫描设备",
            icon = RavenIcons.Outlined.Refresh,
            enabled = !uiState.isScanningCast,
            trailingContent = if (uiState.isScanningCast) {
                {
                    RavenCircularProgress(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = colors.crimson,
                        size = 16.dp,
                    )
                }
            } else {
                null
            },
            onClick = onScanDevices,
        )
        uiState.castDevices.forEach { device ->
            RavenGroupedDivider(insetWithIcon = true)
            val active = uiState.activeCastDevice?.locationUrl == device.locationUrl
            RavenGroupedRow(
                title = device.friendlyName,
                subtitle = device.host,
                icon = if (active) RavenIcons.Filled.CastConnected else RavenIcons.Outlined.Cast,
                iconTint = if (active) colors.crimson else colors.inkPrimary,
                onClick = {
                    onCastToDevice(device)
                    onDismiss()
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerCastSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onScanDevices: () -> Unit,
    onCastToDevice: (LanCastDevice) -> Unit,
    onStopCast: () -> Unit,
    onLaunchSystemExternalPlayer: () -> Boolean,
) {
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "局域网投屏与系统播放器",
        subtitle = stringResource(R.string.player_dlna_cleartext_notice),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (uiState.activeCastDevice != null) {
                RavenGroupedSection(title = "当前投屏连接") {
                    RavenGroupedRow(
                        title = "断开「${uiState.activeCastDevice.friendlyName}」",
                        subtitle = uiState.activeCastDevice.host,
                        icon = RavenIcons.Outlined.Close,
                        destructive = true,
                        onClick = {
                            onStopCast()
                            onDismiss()
                        },
                    )
                }
            }

            PlayerCastDevices(uiState, onDismiss, onScanDevices, onCastToDevice)

            RavenGroupedSection(title = "本地系统播放器") {
                RavenGroupedRow(
                    title = "调用系统 / 第三方播放器打开视频流",
                    icon = RavenIcons.AutoMirrored.OpenInNew,
                    showChevron = true,
                    onClick = {
                        onLaunchSystemExternalPlayer()
                        onDismiss()
                    },
                )
            }
        }
    }
}
