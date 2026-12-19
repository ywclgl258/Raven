package com.raven.app.shared.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.raven.app.shared.designsystem.component.RavenPrimaryButton
import com.raven.app.shared.designsystem.component.RavenSecondaryButton
import com.raven.app.shared.designsystem.component.RavenSectionHeader
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.component.RavenSurfaceCard
import com.raven.app.shared.designsystem.component.RavenTextButton
import com.raven.app.shared.designsystem.component.RavenTextField
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.tabular
import com.raven.app.shared.settings.model.BackupPanelState
import com.raven.app.shared.settings.model.LanSyncPhase
import com.raven.app.shared.settings.model.LanSyncState
import com.raven.app.shared.settings.model.SettingsKeys
import com.raven.app.shared.settings.model.WebDavConfigState
import kotlin.math.roundToInt

/** Encrypted `RVNBK02` backup export/import pane; passphrase stays local and clears on submit. */
@Composable
internal fun BackupRestorePane(
    backup: BackupPanelState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    var passphrase by remember { mutableStateOf("") }
    var payloadJson by remember { mutableStateOf("""{"version":2}""") }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item { RavenSectionHeader(title = "加密备份与恢复", subtitle = "RVNBK02（向后兼容 RVNBK01 解密）") }
        item {
            RavenSurfaceCard {
                Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                    RavenTextField(value = passphrase, onValueChange = { passphrase = it }, label = "备份口令（提交后立即清空）", modifier = Modifier.fillMaxWidth())
                    RavenTextField(value = payloadJson, onValueChange = { payloadJson = it }, label = "导出载荷 JSON", singleLine = false, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                        RavenPrimaryButton(
                            text = if (backup.busy) "处理中…" else "导出 RVNBK02",
                            enabled = !backup.busy,
                            onClick = { val secret = passphrase; passphrase = ""; actions.onExportBackup(secret, payloadJson) },
                        )
                        RavenSecondaryButton(
                            text = "导入解密",
                            enabled = !backup.busy,
                            onClick = { val secret = passphrase; passphrase = ""; actions.onImportBackup(secret) },
                        )
                    }
                    if (!backup.message.isNullOrBlank()) {
                        RavenStatusPill(
                            text = backup.message,
                            tone = if (backup.isError) RavenStatusTone.ERROR else RavenStatusTone.SUCCESS,
                        )
                    }
                    if (!backup.lastExportPath.isNullOrBlank()) {
                        Text(text = "最近导出: ${backup.lastExportPath}", style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                    }
                    if (backup.lastImportCount != null) {
                        Text(text = "最近导入记录数: ${backup.lastImportCount}", style = MaterialTheme.typography.bodySmall.tabular(), color = colors.inkSecondary)
                    }
                }
            }
        }
    }
}

/** WebDAV configuration pane sealing password into OS Vault under [SettingsKeys.WEBDAV_VAULT_AAD]. */
@Composable
internal fun WebDavSettingsPane(
    webDav: WebDavConfigState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    var endpoint by remember(webDav.endpointUrl) { mutableStateOf(webDav.endpointUrl) }
    var username by remember(webDav.username) { mutableStateOf(webDav.username) }
    var secret by remember { mutableStateOf("") }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item { RavenSectionHeader(title = "WebDAV 同步", subtitle = "AAD: ${SettingsKeys.WEBDAV_VAULT_AAD}") }
        item {
            RavenSurfaceCard {
                Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "远端配置", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                        RavenStatusPill(
                            text = if (webDav.hasSavedSecret) "密钥已封存" else "未保存密钥",
                            tone = if (webDav.hasSavedSecret) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
                        )
                    }
                    RavenTextField(value = endpoint, onValueChange = { endpoint = it }, label = "WebDAV 端点 URL", modifier = Modifier.fillMaxWidth())
                    RavenTextField(value = username, onValueChange = { username = it }, label = "用户名", modifier = Modifier.fillMaxWidth())
                    RavenTextField(value = secret, onValueChange = { secret = it }, label = "密码 / Token（保存后立即清空）", modifier = Modifier.fillMaxWidth())
                    RavenPrimaryButton(
                        text = "加密保存",
                        onClick = { val raw = secret; secret = ""; actions.onSaveWebDav(endpoint, username, raw) },
                    )
                    if (!webDav.statusMessage.isNullOrBlank()) {
                        Text(text = webDav.statusMessage, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                    }
                }
            }
        }
    }
}

/** LAN Sync v2 device pairing and transfer finite state machine pane. */
@Composable
internal fun LanSyncSettingsPane(
    lanSync: LanSyncState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    var peerLabel by remember(lanSync.peerLabel) { mutableStateOf(lanSync.peerLabel) }
    var pairingCode by remember { mutableStateOf(lanSync.pairingCode) }
    val tone = when (lanSync.phase) {
        LanSyncPhase.COMPLETED -> RavenStatusTone.SUCCESS
        LanSyncPhase.ERROR -> RavenStatusTone.ERROR
        LanSyncPhase.TRANSFERRING -> RavenStatusTone.BRAND
        LanSyncPhase.PAIRING -> RavenStatusTone.WARNING
        LanSyncPhase.IDLE -> RavenStatusTone.NEUTRAL
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item { RavenSectionHeader(title = "局域网同步（LAN Sync v2）", subtitle = "加密配对与进度跟踪") }
        item {
            RavenSurfaceCard {
                Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "状态: ${lanSync.phase.label}", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                        RavenStatusPill(
                            text = "${(lanSync.progress * 100f).roundToInt()}%",
                            tone = tone,
                        )
                    }
                    RavenTextField(value = peerLabel, onValueChange = { peerLabel = it }, label = "对端设备名称", modifier = Modifier.fillMaxWidth())
                    RavenTextField(value = pairingCode, onValueChange = { pairingCode = it }, label = "配对码（≥ 4 位）", modifier = Modifier.fillMaxWidth())
                    LanSyncControls(phase = lanSync.phase, peerLabel = peerLabel, pairingCode = pairingCode, actions = actions)
                    if (!lanSync.message.isNullOrBlank()) {
                        Text(text = lanSync.message, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun LanSyncControls(
    phase: LanSyncPhase,
    peerLabel: String,
    pairingCode: String,
    actions: SettingsActions,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline), verticalAlignment = Alignment.CenterVertically) {
        if (phase == LanSyncPhase.IDLE || phase == LanSyncPhase.ERROR) {
            RavenPrimaryButton(text = "发起配对", onClick = { actions.onStartLanPairing(peerLabel, pairingCode) })
        }
        if (phase == LanSyncPhase.PAIRING) {
            RavenPrimaryButton(text = "开始传输", onClick = actions.onBeginLanTransfer)
        }
        if (phase == LanSyncPhase.TRANSFERRING) {
            RavenSecondaryButton(text = "模拟完成", onClick = actions.onCompleteLanSync)
        }
        if (phase != LanSyncPhase.IDLE) {
            RavenTextButton(text = "重置", onClick = actions.onResetLanSync)
        }
    }
}
