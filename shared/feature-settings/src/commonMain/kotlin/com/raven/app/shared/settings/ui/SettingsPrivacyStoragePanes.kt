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
import com.raven.app.shared.designsystem.component.RavenDivider
import com.raven.app.shared.designsystem.component.RavenFilterChip
import com.raven.app.shared.designsystem.component.RavenPrimaryButton
import com.raven.app.shared.designsystem.component.RavenSecondaryButton
import com.raven.app.shared.designsystem.component.RavenSectionHeader
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.component.RavenSurfaceCard
import com.raven.app.shared.designsystem.component.RavenSwitchRow
import com.raven.app.shared.designsystem.component.RavenTextField
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.tabular
import com.raven.app.shared.settings.model.PrivacySettingsState
import com.raven.app.shared.settings.model.StorageRootMode
import com.raven.app.shared.settings.model.StorageSettingsState

/** Privacy, incognito controls, hidden lists, and PIN v2 setup/verification pane. */
@Composable
internal fun PrivacySecurityPane(
    privacy: PrivacySettingsState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item { RavenSectionHeader(title = "隐私与安全", subtitle = "无痕隔离与 PIN v2 哈希保护") }
        item {
            RavenSurfaceCard {
                RavenSwitchRow(
                    title = "全局无痕模式",
                    subtitle = "开启后所有站点不写入浏览历史与缓存",
                    checked = privacy.globalIncognito,
                    onCheckedChange = actions.onGlobalIncognito,
                )
            }
        }
        item { SiteIncognitoCard(privacy.siteIncognitoIds, actions.onSiteIncognito) }
        item { HiddenCollectionsCard(privacy.hiddenSiteIds, privacy.hiddenShelfIds, actions) }
        item { PinV2Card(privacy.pinConfigured, privacy.pinLockStatusMessage, actions.onConfigurePin, actions.onVerifyPin) }
    }
}

@Composable
private fun SiteIncognitoCard(
    siteIncognitoIds: Set<String>,
    onToggle: (String, Boolean) -> Unit,
) {
    var siteInput by remember { mutableStateOf("") }
    RavenSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
            Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline), verticalAlignment = Alignment.CenterVertically) {
                RavenTextField(value = siteInput, onValueChange = { siteInput = it }, label = "按站点设置无痕", modifier = Modifier.weight(1f))
                RavenSecondaryButton(text = "启用", onClick = { onToggle(siteInput, true); siteInput = "" })
            }
            if (siteIncognitoIds.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                    siteIncognitoIds.sorted().forEach { site ->
                        RavenFilterChip(label = "$site (关闭)", selected = true, onClick = { onToggle(site, false) })
                    }
                }
            }
        }
    }
}

@Composable
private fun HiddenCollectionsCard(
    hiddenSites: Set<String>,
    hiddenShelves: Set<String>,
    actions: SettingsActions,
) {
    val colors = LocalRavenColors.current
    var siteId by remember { mutableStateOf("") }
    var shelfId by remember { mutableStateOf("") }
    RavenSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
            Text(text = "隐藏站点（${hiddenSites.size}）", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline), verticalAlignment = Alignment.CenterVertically) {
                RavenTextField(value = siteId, onValueChange = { siteId = it }, label = "站点 ID", modifier = Modifier.weight(1f))
                RavenSecondaryButton(text = "隐藏", onClick = { actions.onToggleHiddenSite(siteId, true); siteId = "" })
            }
            RavenDivider()
            Text(text = "隐藏书架（${hiddenShelves.size}）", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline), verticalAlignment = Alignment.CenterVertically) {
                RavenTextField(value = shelfId, onValueChange = { shelfId = it }, label = "书架 ID", modifier = Modifier.weight(1f))
                RavenSecondaryButton(text = "隐藏", onClick = { actions.onToggleHiddenShelf(shelfId, true); shelfId = "" })
            }
        }
    }
}

@Composable
private fun PinV2Card(
    pinConfigured: Boolean,
    statusMessage: String?,
    onConfigure: (String) -> Unit,
    onVerify: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    // Kept strictly local; cleared immediately after submission so plaintext never enters StateFlow.
    var pinInput by remember { mutableStateOf("") }
    RavenSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(text = "应用锁 PIN v2", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                RavenStatusPill(
                    text = if (pinConfigured) "已配置" else "未配置",
                    tone = if (pinConfigured) RavenStatusTone.SUCCESS else RavenStatusTone.NEUTRAL,
                )
            }
            RavenTextField(value = pinInput, onValueChange = { pinInput = it }, label = "输入 PIN（提交后立即清空）", modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                RavenPrimaryButton(text = "设置 PIN", onClick = { val raw = pinInput; pinInput = ""; onConfigure(raw) })
                RavenSecondaryButton(text = "校验 PIN", onClick = { val raw = pinInput; pinInput = ""; onVerify(raw) })
            }
            if (!statusMessage.isNullOrBlank()) {
                Text(text = statusMessage, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
            }
        }
    }
}

/** Storage location selector and `PRIVATE -> SHARED` SHA-256 verified migration pane. */
@Composable
internal fun StorageSettingsPane(
    storage: StorageSettingsState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    var privateRoot by remember { mutableStateOf("") }
    var sharedRoot by remember { mutableStateOf("") }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = RavenSpacing.Inline),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item { RavenSectionHeader(title = "存储与迁移", subtitle = "支持 PRIVATE → SHARED 全量校验迁移") }
        item {
            RavenSurfaceCard {
                Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                    StorageRootMode.entries.forEach { mode ->
                        RavenFilterChip(
                            label = mode.label,
                            selected = storage.activeRoot == mode,
                            onClick = { actions.onStorageRootMode(mode) },
                        )
                    }
                }
            }
        }
        item {
            RavenSurfaceCard {
                Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                    RavenTextField(value = privateRoot, onValueChange = { privateRoot = it }, label = "源目录（PRIVATE）", modifier = Modifier.fillMaxWidth())
                    RavenTextField(value = sharedRoot, onValueChange = { sharedRoot = it }, label = "目标目录（SHARED）", modifier = Modifier.fillMaxWidth())
                    RavenPrimaryButton(
                        text = if (storage.migrating) "迁移中…" else "开始校验迁移",
                        enabled = !storage.migrating,
                        onClick = { actions.onMigrateStorage(privateRoot, sharedRoot) },
                    )
                    if (!storage.statusMessage.isNullOrBlank()) {
                        RavenStatusPill(text = storage.statusMessage, tone = RavenStatusTone.BRAND)
                    }
                }
            }
        }
        val summary = storage.lastMigration
        if (summary != null) {
            item { MigrationSummaryCard(summary) }
        }
    }
}

@Composable
private fun MigrationSummaryCard(summary: com.raven.app.shared.bridge.MigrationSummaryModel) {
    val colors = LocalRavenColors.current
    RavenSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight)) {
            Text(text = "最近迁移摘要", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
            Text(
                text = "复制 ${summary.copiedFiles} · 跳过 ${summary.skippedFiles} · 图库目录 ${summary.galleryDirsCompleted}",
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = colors.inkSecondary,
            )
            Text(
                text = "总字节 ${summary.totalBytes} B",
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
            )
            RavenStatusPill(
                text = if (summary.verifiedSha256) "SHA-256 校验通过" else "SHA-256 校验失败",
                tone = if (summary.verifiedSha256) RavenStatusTone.SUCCESS else RavenStatusTone.ERROR,
            )
        }
    }
}
