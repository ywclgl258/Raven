package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors

internal fun LazyListScope.discoveredDevices(
    uiState: LanSyncUiState,
    onSyncWithPeer: (DiscoveredLanPeer, String?, Boolean) -> Unit,
    colors: RavenExtendedColors,
    onOpen: (LanSyncDialog) -> Unit,
    onPair: (DiscoveredLanPeer) -> Unit,
) {
    item(key = "section_discovered_peers") {
        RavenGroupedSection(
            title = "附近渡鸦设备 (${uiState.discoveredPeers.size})",
            footer = "请确保所有设备连接在同一个局域网 Wi-Fi 下，并都在各自设备上打开“局域网多设备同步”页面。",
        ) {
            if (uiState.discoveredPeers.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (uiState.isDiscoverable) {
                            "暂未发现附近设备，正在持续监听 mDNS 与局域网广播信标…"
                        } else {
                            "已关闭自动发现开关，可通过下方二维码配对或手动输入局域网 IP 连接"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkSecondary,
                    )
                }
            } else {
                uiState.discoveredPeers.forEachIndexed { index, peer ->
                    if (index > 0) {
                        RavenGroupedDivider()
                    }
                    DiscoveredPeerRow(
                        peer = peer,
                        syncMode = uiState.selectedSyncMode,
                        isSyncingThisPeer = uiState.syncingPeerId == peer.deviceId,
                        anyBusy = uiState.isBusy,
                        onClickSync = {
                            if (peer.isTrusted) {
                                onSyncWithPeer(peer, null, true)
                            } else {
                                onPair(peer)
                            }
                        },
                        onClickPairWithPin = {
                            onPair(peer)
                        },
                    )
                }
            }
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "二维码配对（选图识码 / 粘贴配对链接）",
                subtitle = "识别对端展示的 raven-lan://v1 一次性二维码自动建立加密配对",
                icon = RavenIcons.Outlined.QrCodeScanner,
                showChevron = true,
                onClick = { onOpen(LanSyncDialog.QR_IMPORT) },
                modifier = Modifier.testTag("lan_sync_qr_import_row"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "手动输入局域网 IP:端口 连接",
                subtitle = "当路由器开启 AP 隔离或跨网段组网无法自动发现时使用",
                icon = RavenIcons.Outlined.AddLink,
                showChevron = true,
                onClick = { onOpen(LanSyncDialog.MANUAL) },
                modifier = Modifier.testTag("lan_sync_manual_connect_row"),
            )
        }
    }
}
