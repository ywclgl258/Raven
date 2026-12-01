package com.raven.app.feature.settings.lansync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.feature.settings.SettingsPrimaryButton
import com.raven.app.feature.settings.SettingsSecondaryButton

@Composable
internal fun DiscoveredPeerRow(
    peer: DiscoveredLanPeer,
    syncMode: LanSyncMode,
    isSyncingThisPeer: Boolean,
    anyBusy: Boolean,
    onClickSync: () -> Unit,
    onClickPairWithPin: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("lan_sync_peer_${peer.deviceId}"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PeerIdentity(peer)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsPrimaryButton(
                text = if (isSyncingThisPeer) {
                    "同步中…"
                } else if (peer.isTrusted) {
                    "一键${syncMode.displayLabel}"
                } else {
                    "配对并${syncMode.displayLabel}"
                },
                icon = RavenIcons.Outlined.Sync,
                loading = isSyncingThisPeer,
                enabled = !anyBusy,
                onClick = onClickSync,
                modifier = Modifier
                    .weight(1f)
                    .testTag("lan_sync_peer_action_${peer.deviceId}"),
            )
            if (peer.isTrusted) {
                SettingsSecondaryButton(
                    text = "输码重配",
                    enabled = !anyBusy,
                    onClick = onClickPairWithPin,
                )
            }
        }
    }
}

@Composable
private fun PeerIdentity(peer: DiscoveredLanPeer) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = peer.deviceName,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
            )
            Text(
                text = buildString {
                    append(peer.host)
                    append(':')
                    append(peer.port)
                    if (peer.appVersion.isNotBlank()) {
                        append(" · v")
                        append(peer.appVersion)
                    }
                    append(" · ")
                    append(peer.source.badgeLabel)
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
        }
        RavenStatusPill(
            text = if (peer.isTrusted) "已信任" else "未配对",
            tone = if (peer.isTrusted) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
        )
    }
}
