package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.TrustedLanPeer
import com.raven.app.feature.settings.SettingsFormatters
import com.raven.app.feature.settings.SettingsNoticeBanner
import com.raven.app.feature.settings.SettingsSecondaryButton
import androidx.compose.foundation.lazy.LazyListScope

internal fun LazyListScope.trustedDevicesAndEvents(uiState: LanSyncUiState, onRemove: (TrustedLanPeer) -> Unit) {
    // 5. 已信任设备
    if (uiState.trustedPeers.isNotEmpty()) {
        item(key = "section_trusted_peers") {
            RavenGroupedSection(
                title = "已信任的配对设备 (${uiState.trustedPeers.size})",
                footer = "已信任设备存储在本机硬件级 KeyStore 加密存储中，再次连接时无需重新输入配对码。",
            ) {
                uiState.trustedPeers.forEachIndexed { index, trusted ->
                    if (index > 0) {
                        RavenGroupedDivider()
                    }
                    RavenGroupedRow(
                        title = trusted.deviceName,
                        subtitle = buildString {
                            append("指纹 ")
                            append(LanSyncCrypto.deviceFingerprint(trusted.deviceId))
                            if (trusted.lastSyncedAtMs > 0L) {
                                append(" · 上次同步 ")
                                append(SettingsFormatters.formatTimestamp(trusted.lastSyncedAtMs))
                            }
                        },
                        icon = RavenIcons.Outlined.Devices,
                        trailingContent = {
                            SettingsSecondaryButton(
                                text = "移除",
                                destructive = true,
                                icon = RavenIcons.Outlined.DeleteOutline,
                                enabled = !uiState.isBusy,
                                onClick = { onRemove(trusted) },
                            )
                        },
                        modifier = Modifier.testTag("lan_sync_trusted_${trusted.deviceId}"),
                    )
                }
            }
        }
    }

    // 6. 最近收到的同步动态
    if (uiState.incomingEvents.isNotEmpty()) {
        item(key = "section_incoming_events") {
            RavenGroupedSection(title = "本次会话同步记录") {
                uiState.incomingEvents.forEachIndexed { index, event ->
                    if (index > 0) {
                        RavenGroupedDivider()
                    }
                    RavenGroupedRow(
                        title = "${event.peerDeviceName} · ${event.mode.displayLabel}",
                        subtitle = SettingsFormatters.formatTimestamp(event.completedAtMs),
                        value = event.mergedSummary?.let { "${it.favoritesCount} 收藏" } ?: "已发送快照",
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.syncNotices(uiState: LanSyncUiState) {
    item(key = "lan_sync_security_notice") {
        SettingsNoticeBanner(
            title = "局域网点对点加密直连",
            message = "采用 ECDH (P-256) + AES-256-GCM 端到端加密传输，仅限局域网私有网段（10.x / 172.16-31.x / 192.168.x）。默认同步仅传收藏、进度与片单元数据；仅在手动选择「离线媒体快传」时才会逐块加密发送所选离线媒体。绝不传输站点登录态、Cookie 或密码。",
            icon = RavenIcons.Outlined.Shield,
            tone = RavenStatusTone.NEUTRAL,
        )
    }

    if (!uiState.errorMessage.isNullOrBlank()) {
        item(key = "lan_sync_error_banner") {
            SettingsNoticeBanner(
                title = "同步提示",
                message = uiState.errorMessage,
                tone = RavenStatusTone.ERROR,
                modifier = Modifier.testTag("lan_sync_error_banner"),
            )
        }
    }

    if (!uiState.statusMessage.isNullOrBlank()) {
        item(key = "lan_sync_status_banner") {
            SettingsNoticeBanner(
                title = "状态通知",
                message = uiState.statusMessage,
                tone = RavenStatusTone.SUCCESS,
                modifier = Modifier.testTag("lan_sync_status_banner"),
            )
        }
    }
}
