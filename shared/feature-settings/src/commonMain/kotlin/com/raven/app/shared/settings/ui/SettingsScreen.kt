package com.raven.app.shared.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.component.LocalRavenBreakpointSpec
import com.raven.app.shared.designsystem.component.RavenDivider
import com.raven.app.shared.designsystem.component.RavenFilterChip
import com.raven.app.shared.designsystem.component.RavenListItem
import com.raven.app.shared.designsystem.component.RavenLoadingIndicator
import com.raven.app.shared.designsystem.component.RavenPrimaryButton
import com.raven.app.shared.designsystem.component.RavenResponsiveContainer
import com.raven.app.shared.designsystem.component.RavenSectionHeader
import com.raven.app.shared.designsystem.component.RavenSliderRow
import com.raven.app.shared.designsystem.component.RavenStatusPill
import com.raven.app.shared.designsystem.component.RavenStatusTone
import com.raven.app.shared.designsystem.component.RavenSurfaceCard
import com.raven.app.shared.designsystem.component.RavenSurfaceTier
import com.raven.app.shared.designsystem.component.RavenSwitchRow
import com.raven.app.shared.designsystem.component.RavenTextButton
import com.raven.app.shared.designsystem.component.RavenTextField
import com.raven.app.shared.designsystem.component.RavenTopBar
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.HARMONYOS_SANS_ATTRIBUTION
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.RavenThemeMode
import com.raven.app.shared.designsystem.theme.RavenWindowWidthClass
import com.raven.app.shared.settings.model.SettingsSection
import com.raven.app.shared.settings.model.StorageRootMode
import com.raven.app.shared.settings.state.SettingsStateHolder
import com.raven.app.shared.settings.state.SettingsUiState
import kotlin.math.roundToInt

/** Event callbacks bridging [SettingsScreen] to [SettingsStateHolder]. */
data class SettingsActions(
    val onSelectSection: (SettingsSection) -> Unit = {},
    val onNavigateBack: () -> Unit = {},
    val onThemeMode: (RavenThemeMode) -> Unit = {},
    val onReduceMotion: (Boolean) -> Unit = {},
    val onReduceTransparency: (Boolean) -> Unit = {},
    val onDefaultSiteId: (String) -> Unit = {},
    val onAutoScrollSpeed: (Float) -> Unit = {},
    val onGlobalIncognito: (Boolean) -> Unit = {},
    val onSiteIncognito: (String, Boolean) -> Unit = { _, _ -> },
    val onToggleHiddenSite: (String, Boolean) -> Unit = { _, _ -> },
    val onToggleHiddenShelf: (String, Boolean) -> Unit = { _, _ -> },
    val onConfigurePin: (String) -> Unit = {},
    val onVerifyPin: (String) -> Unit = {},
    val onStorageRootMode: (StorageRootMode) -> Unit = {},
    val onMigrateStorage: (String, String) -> Unit = { _, _ -> },
    val onExportBackup: (passphrase: String, payloadJson: String) -> Unit = { _, _ -> },
    val onImportBackup: (passphrase: String) -> Unit = {},
    val onSaveWebDav: (url: String, username: String, secret: String) -> Unit = { _, _, _ -> },
    val onStartLanPairing: (peer: String, code: String) -> Unit = { _, _ -> },
    val onBeginLanTransfer: () -> Unit = {},
    val onCompleteLanSync: () -> Unit = {},
    val onResetLanSync: () -> Unit = {},
    val onClearMessages: () -> Unit = {},
)

/** Stateful entry composable binding [SettingsStateHolder] to [SettingsScreen]. */
@Composable
fun SettingsRoute(
    stateHolder: SettingsStateHolder,
    modifier: Modifier = Modifier,
) {
    val uiState by stateHolder.state.collectAsState()
    val actions = remember(stateHolder) {
        SettingsActions(
            onSelectSection = stateHolder::selectSection,
            onNavigateBack = stateHolder::navigateBackOnCompact,
            onThemeMode = stateHolder::setThemeMode,
            onReduceMotion = stateHolder::setReduceMotion,
            onReduceTransparency = stateHolder::setReduceTransparency,
            onDefaultSiteId = stateHolder::setDefaultSiteId,
            onAutoScrollSpeed = stateHolder::setAutoScrollSpeedDp,
            onGlobalIncognito = stateHolder::setGlobalIncognito,
            onSiteIncognito = stateHolder::setSiteIncognito,
            onToggleHiddenSite = stateHolder::toggleHiddenSite,
            onToggleHiddenShelf = stateHolder::toggleHiddenShelf,
            onConfigurePin = stateHolder::configurePin,
            onVerifyPin = stateHolder::verifyPin,
            onStorageRootMode = stateHolder::setStorageRootMode,
            onMigrateStorage = stateHolder::migratePrivateToShared,
            onExportBackup = { passphrase, payload -> stateHolder.exportBackup(passphrase, payload) },
            onImportBackup = { passphrase -> stateHolder.importBackup(passphrase) },
            onSaveWebDav = stateHolder::saveWebDavConfig,
            onStartLanPairing = stateHolder::startLanPairing,
            onBeginLanTransfer = stateHolder::beginLanTransfer,
            onCompleteLanSync = { stateHolder.completeLanSync() },
            onResetLanSync = stateHolder::resetLanSync,
            onClearMessages = stateHolder::clearMessages,
        )
    }
    SettingsScreen(state = uiState, actions = actions, modifier = modifier)
}

/** Adaptive HarmonyOS v5.0 Settings workspace (two-pane on EXPANDED/LARGE, single-pane otherwise). */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    RavenResponsiveContainer(modifier = modifier) {
        val widthClass = LocalRavenBreakpointSpec.current.widthClass
        val isTwoPane = widthClass == RavenWindowWidthClass.EXPANDED ||
            widthClass == RavenWindowWidthClass.LARGE
        Column(modifier = Modifier.fillMaxSize()) {
            SettingsHeader(state = state, isTwoPane = isTwoPane, onBack = actions.onNavigateBack)
            SettingsStatusBanner(state = state, onDismiss = actions.onClearMessages)
            if (state.isLoading) {
                RavenLoadingIndicator(label = "正在读取配置…", modifier = Modifier.fillMaxWidth())
            } else if (isTwoPane) {
                Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(RavenSpacing.GridRow)) {
                    SettingsSectionList(
                        selected = state.selectedSection,
                        highlightSelected = true,
                        onSelect = actions.onSelectSection,
                        modifier = Modifier.width(280.dp),
                    )
                    SettingsDetailPane(state = state, actions = actions, modifier = Modifier.weight(1f))
                }
            } else if (state.showingDetailOnCompact) {
                SettingsDetailPane(state = state, actions = actions, modifier = Modifier.weight(1f))
            } else {
                SettingsSectionList(
                    selected = state.selectedSection,
                    highlightSelected = false,
                    onSelect = actions.onSelectSection,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SettingsHeader(state: SettingsUiState, isTwoPane: Boolean, onBack: () -> Unit) {
    val showBack = !isTwoPane && state.showingDetailOnCompact
    RavenTopBar(
        title = if (showBack) state.selectedSection.label else "设置",
        subtitle = if (showBack) state.selectedSection.subtitle else "偏好、隐私、存储与同步",
        largeTitle = !showBack,
        navigationIcon = if (showBack) RavenIcons.Back else null,
        navigationDescription = if (showBack) "返回设置列表" else null,
        onNavigationClick = if (showBack) onBack else null,
    )
}

@Composable
private fun SettingsStatusBanner(state: SettingsUiState, onDismiss: () -> Unit) {
    val message = state.errorMessage ?: state.statusMessage ?: return
    val tone = if (state.errorMessage != null) RavenStatusTone.ERROR else RavenStatusTone.SUCCESS
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenStatusPill(text = message, tone = tone, modifier = Modifier.weight(1f, fill = false))
        RavenTextButton(text = "关闭", onClick = onDismiss)
    }
}

@Composable
private fun SettingsSectionList(
    selected: SettingsSection,
    highlightSelected: Boolean,
    onSelect: (SettingsSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bottomInset = if (LocalRavenBreakpointSpec.current.widthClass == RavenWindowWidthClass.COMPACT) {
        96.dp
    } else {
        RavenSpacing.PageBottom
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(top = RavenSpacing.Inline, bottom = bottomInset),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
    ) {
        items(SettingsSection.entries, key = { it.name }) { section ->
            val tier = if (highlightSelected && section == selected) RavenSurfaceTier.SURFACE_2 else RavenSurfaceTier.SURFACE_1
            RavenSurfaceCard(tier = tier, bordered = highlightSelected && section == selected) {
                RavenListItem(
                    title = section.label,
                    subtitle = section.subtitle,
                    leadingIcon = sectionIcon(section),
                    onClick = { onSelect(section) },
                    trailingContent = { RavenIconChevron(highlightSelected && section == selected) },
                )
            }
        }
    }
}

@Composable
private fun RavenIconChevron(selected: Boolean) {
    val label = if (selected) "当前" else ""
    if (label.isNotEmpty()) {
        RavenStatusPill(text = label, tone = RavenStatusTone.BRAND)
    }
}

private fun sectionIcon(section: SettingsSection): ImageVector = when (section) {
    SettingsSection.GENERAL -> RavenIcons.Settings
    SettingsSection.PRIVACY_SECURITY -> RavenIcons.Lock
    SettingsSection.STORAGE -> RavenIcons.Folder
    SettingsSection.BACKUP_RESTORE -> RavenIcons.DownloadDone
    SettingsSection.WEBDAV -> RavenIcons.CloudSync
    SettingsSection.LAN_SYNC -> RavenIcons.Share
    SettingsSection.ABOUT -> RavenIcons.Info
}

@Composable
private fun SettingsDetailPane(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    when (state.selectedSection) {
        SettingsSection.GENERAL -> GeneralSettingsPane(state, actions, modifier)
        SettingsSection.PRIVACY_SECURITY -> PrivacySecurityPane(state.privacy, actions, modifier)
        SettingsSection.STORAGE -> StorageSettingsPane(state.storage, actions, modifier)
        SettingsSection.BACKUP_RESTORE -> BackupRestorePane(state.backup, actions, modifier)
        SettingsSection.WEBDAV -> WebDavSettingsPane(state.webDav, actions, modifier)
        SettingsSection.LAN_SYNC -> LanSyncSettingsPane(state.lanSync, actions, modifier)
        SettingsSection.ABOUT -> AboutSettingsPane(modifier)
    }
}

@Composable
private fun GeneralSettingsPane(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    var defaultSite by remember(state.general.defaultSiteId) { mutableStateOf(state.general.defaultSiteId) }
    val bottomInset = if (LocalRavenBreakpointSpec.current.widthClass == RavenWindowWidthClass.COMPACT) {
        96.dp
    } else {
        RavenSpacing.PageBottom
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = RavenSpacing.Inline, bottom = bottomInset),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item { RavenSectionHeader(title = "外观与体验", subtitle = "遵循 HarmonyOS v5.0 视觉规范") }
        item {
            RavenSurfaceCard {
                Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
                    ThemeModeSelector(selected = state.general.themeMode, onSelect = actions.onThemeMode)
                    RavenDivider()
                    RavenSwitchRow("减弱动效", state.general.reduceMotion, actions.onReduceMotion, subtitle = "关闭 Shimmer 与弹性位移动画")
                    RavenSwitchRow("减弱透明度", state.general.reduceTransparency, actions.onReduceTransparency, subtitle = "用实色表面替代毛玻璃层")
                    RavenSliderRow(
                        title = "自动滚动速度",
                        value = state.general.autoScrollSpeedDp,
                        onValueChange = actions.onAutoScrollSpeed,
                        valueRange = 12f..240f,
                        valueLabel = "${state.general.autoScrollSpeedDp.roundToInt()} dp/s",
                    )
                }
            }
        }
        item {
            RavenSurfaceCard {
                Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline), verticalAlignment = Alignment.CenterVertically) {
                    RavenTextField(value = defaultSite, onValueChange = { defaultSite = it }, label = "默认启动站点 ID", modifier = Modifier.weight(1f))
                    RavenPrimaryButton(text = "保存", onClick = { actions.onDefaultSiteId(defaultSite) })
                }
            }
        }
    }
}

@Composable
private fun ThemeModeSelector(selected: RavenThemeMode, onSelect: (RavenThemeMode) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
        RavenFilterChip(label = "深色", selected = selected == RavenThemeMode.DARK, onClick = { onSelect(RavenThemeMode.DARK) })
        RavenFilterChip(label = "浅色", selected = selected == RavenThemeMode.LIGHT, onClick = { onSelect(RavenThemeMode.LIGHT) })
        RavenFilterChip(label = "跟随系统", selected = selected == RavenThemeMode.SYSTEM, onClick = { onSelect(RavenThemeMode.SYSTEM) })
    }
}

@Composable
private fun AboutSettingsPane(modifier: Modifier = Modifier) {
    val colors = LocalRavenColors.current
    val bottomInset = if (LocalRavenBreakpointSpec.current.widthClass == RavenWindowWidthClass.COMPACT) {
        96.dp
    } else {
        RavenSpacing.PageBottom
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = RavenSpacing.Inline, bottom = bottomInset),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        item { RavenSectionHeader(title = "关于 Raven v2", subtitle = "Kotlin Multiplatform + Rust Core") }
        item {
            RavenSurfaceCard {
                Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
                    Text(text = "渡鸦（Raven）多平台架构", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                    Text(
                        text = "Android 与 Windows Desktop 共享同一套 HarmonyOS v5.0 设计语言与 Rust 安全核心。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkSecondary,
                    )
                    RavenDivider()
                    Text(text = "字体许可声明", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
                    Text(text = HARMONYOS_SANS_ATTRIBUTION, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
                }
            }
        }
    }
}
