package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.security.TrustedLanPeer
import com.raven.app.feature.settings.SettingsNavigator
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun LanSyncTopBar(
    uiState: LanSyncUiState,
    navigator: SettingsNavigator,
    onRefreshDiscovery: () -> Unit,
    colors: RavenExtendedColors,
) {
    RavenTopBar(
        title = "局域网多设备同步",
        subtitle = "同一 Wi-Fi 自动发现 · 端到端加密",
        navigationIcon = {
            RavenIconButton(
                onClick = navigator::navigateBack,
                modifier = Modifier.testTag("lan_sync_back_button"),
                contentDescription = "返回",
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
        actions = {
            RavenIconButton(
                onClick = onRefreshDiscovery,
                enabled = !uiState.isBusy,
                modifier = Modifier.testTag("lan_sync_refresh_button"),
                contentDescription = "重新扫描设备",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Refresh,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
    )
}

@Composable
internal fun LanSyncScreenLayout(
    uiState: LanSyncUiState,
    navigator: SettingsNavigator,
    onToggleDiscoverable: (Boolean) -> Unit,
    onRefreshDiscovery: () -> Unit,
    onRegeneratePin: () -> Unit,
    onSelectSyncMode: (LanSyncMode) -> Unit,
    onSyncWithPeer: (DiscoveredLanPeer, String?, Boolean) -> Unit,
    modifier: Modifier,
    colors: RavenExtendedColors,
    onOpen: (LanSyncDialog) -> Unit,
    onPair: (DiscoveredLanPeer) -> Unit,
    onRemove: (TrustedLanPeer) -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("lan_sync_screen"),
    ) {
        LanSyncTopBar(uiState, navigator, onRefreshDiscovery, colors)

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            syncNotices(uiState)

            // 1. 本机服务状态与配对码
            item(key = "section_local_host") {
                LanLocalHostSection(uiState, onToggleDiscoverable, onRegeneratePin, colors, onOpen)
            }

            // 2. 同步模式
            syncModeSelector(uiState, onSelectSyncMode)

            // 3. 附近渡鸦设备（拉取预览改用底部弹出面板，避免下滑后不可见）
            discoveredDevices(uiState, onSyncWithPeer, colors, onOpen, onPair)

            trustedDevicesAndEvents(uiState, onRemove)
        }
    }
}
