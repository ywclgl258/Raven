package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons

internal fun LazyListScope.generalGroup(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    actions: SettingsPageActions,
    onOpenSheet: (SettingsSheetKind) -> Unit,
    visibleGroups: Set<SettingsGroup>,
) {
    settingsGroup(SettingsGroup.GENERAL, visibleGroups) {
        SettingsGeneralGroup(
            title = SettingsGroup.GENERAL.label,
            uiState = uiState,
            actions = actions,
            onOpenStartupDefaultSitePicker = { onOpenSheet(SettingsSheetKind.STARTUP_DEFAULT_SITE) },
            onOpenTagDictionary = navigator::openTagDictionary,
        )
        Spacer(modifier = Modifier.height(12.dp))
        ThemeAppearanceSettings(
            mode = uiState.settings.themeMode,
            dynamicColorEnabled = uiState.settings.dynamicColorEnabled,
            onSelectMode = actions.appearance.onSelectThemeMode,
            onToggleDynamicColor = actions.appearance.onToggleDynamicColor,
        )
    }
}

internal fun LazyListScope.mediaAndStorageGroups(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    actions: SettingsPageActions,
    onOpenSheet: (SettingsSheetKind) -> Unit,
    visibleGroups: Set<SettingsGroup>,
    upscale: UpscaleModelRowState,
) {
    // 3. 视频播放
    settingsGroup(SettingsGroup.PLAYBACK, visibleGroups) {
        SettingsVideoPlaybackGroup(
            title = SettingsGroup.PLAYBACK.label,
            uiState = uiState,
            onOpenQualityPicker = { onOpenSheet(SettingsSheetKind.QUALITY) },
            onChangeDefaultSpeed = actions.playback.onChangeDefaultSpeed,
            onToggleAutoplayVideo = actions.playback.onToggleAutoplayVideo,
            onToggleAutoFullscreen = actions.playback.onToggleAutoFullscreen,
            onToggleBackgroundAudio = actions.playback.onToggleBackgroundAudio,
            onToggleAutoPip = actions.playback.onToggleAutoPip,
            onToggleStreamCache = actions.cache.onToggleStreamCache,
            onToggleSeekCache = actions.cache.onToggleSeekCache,
        )
    }

    // 4. 漫画与写真阅读
    settingsGroup(SettingsGroup.READING, visibleGroups) {
        SettingsReadingGroup(
            title = SettingsGroup.READING.label,
            uiState = uiState,
            onToggleReaderTapZones = actions.reader.onToggleReaderTapZones,
            onToggleReaderShowStatusBar = actions.reader.onToggleReaderShowStatusBar,
            onToggleReaderAutoSplit = actions.reader.onToggleReaderAutoSplit,
            onChangeReaderPrefetch = actions.reader.onChangeReaderPrefetch,
            onChangeReaderMemoryBudget = actions.reader.onChangeReaderMemoryBudget,
            onChangeImageLoadConcurrency = actions.diagnostics.onChangeImageLoadConcurrency,
            onChangeReaderImageUpscaleScale = actions.reader.onChangeReaderImageUpscaleScale,
            upscale = upscale,
        )
    }

    // 5. 下载、存储与缓存
    settingsGroup(SettingsGroup.STORAGE, visibleGroups) {
        SettingsStorageCacheGroup(
            title = SettingsGroup.STORAGE.label,
            uiState = uiState,
            onToggleDownloadUnmeteredOnly = actions.cache.onToggleDownloadUnmeteredOnly,
            onSelectOfflineCleanup = actions.cache.onSelectOfflineCleanup,
            onSelectSeriesRetentionMaxChapters = actions.sync.onSelectSeriesRetentionMaxChapters,
            onToggleAutoDeleteReadChapters = actions.sync.onToggleAutoDeleteReadChapters,
            onOpenStorageMigration = navigator::openStorageMigration,
            onOpenStorageHealth = navigator::openStorageHealth,
            onOpenDuplicateScanner = navigator::openDuplicateScanner,
            onClearReadingCache = actions.cache.onClearReadingCache,
            onClearStreamingAndSeekCaches = actions.cache.onClearStreamingAndSeekCaches,
            onClearImageCache = actions.cache.onClearImageCache,
            onClearAllCaches = actions.cache.onClearAllCaches,
        )
    }
}

internal fun LazyListScope.backgroundSyncGroup(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    actions: SettingsPageActions,
    visibleGroups: Set<SettingsGroup>,
) {
    settingsGroup(SettingsGroup.SYNC, visibleGroups) {
        RavenGroupedSection(
            title = SettingsGroup.SYNC.label,
            footer = "后台同步仅在联网时执行；通知摘要遵循隐私红线，开启应用锁或无痕模式时自动脱敏。",
        ) {
            RavenGroupedSwitchRow(
                title = "后台检查订阅更新",
                subtitle = "联网时约每 12 小时检查标签、保存的搜索和追更作品",
                icon = RavenIcons.Outlined.Sync,
                checked = uiState.settings.backgroundSubscriptionSync,
                onCheckedChange = actions.sync.onToggleBackgroundSync,
                modifier = Modifier.testTag("settings_background_sync_switch"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            SeriesAutoCacheSettings(uiState.settings.seriesAutoCacheCount, actions.diagnostics.onSeriesCacheCount)
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedSwitchRow(
                title = "收件箱更新通知",
                subtitle = "后台发现新内容时发送摘要",
                icon = RavenIcons.Outlined.Notifications,
                checked = uiState.settings.updateNotificationsEnabled,
                onCheckedChange = actions.update.onToggleUpdateNotifications,
                modifier = Modifier.testTag("settings_update_notifications_switch"),
            )
            if (uiState.settings.updateNotificationsEnabled && actions.update.onOpenNotificationSettings != null) {
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "开启系统通知权限",
                    icon = RavenIcons.Outlined.Notifications,
                    showChevron = true,
                    onClick = actions.update.onOpenNotificationSettings,
                )
            }
            if (!uiState.isDecoySession) {
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "WebDAV 云同步",
                    subtitle = if (uiState.settings.webDavAutoSync.hasConflict) "发现远端更新，需要确认合并" else "配置或查看加密同步状态",
                    icon = RavenIcons.Outlined.Sync,
                    showChevron = true,
                    onClick = navigator::openWebDav,
                )
            }
        }
    }
}

internal fun LazyListScope.dataGroup(
    uiState: SettingsUiState,
    navigator: SettingsNavigator,
    actions: SettingsPageActions,
    onOpenSheet: (SettingsSheetKind) -> Unit,
    visibleGroups: Set<SettingsGroup>,
) {
    settingsGroup(SettingsGroup.ABOUT, visibleGroups) {
        RavenGroupedSection(
            title = SettingsGroup.ABOUT.label,
            footer = "备份仅包含收藏、历史、片单、书签、订阅、屏蔽词及可迁移设置，绝不包含账号凭据或媒体文件。",
        ) {
            if (!uiState.isDecoySession) {
                RavenGroupedRow(
                    title = "加密备份与恢复",
                    subtitle = "支持 Raven 原生 (RVNBK02) 及旧版 RVNBK01、R34V (R34VBK01) 加密备份导入",
                    icon = RavenIcons.Outlined.Backup,
                    showChevron = true,
                    onClick = navigator::openBackupRestore,
                    modifier = Modifier.testTag("settings_backup_restore_row"),
                )
                RavenGroupedDivider(insetWithIcon = true)
            }
            RavenGroupedRow(
                title = "局域网多设备同步",
                subtitle = "同一 Wi-Fi 自动发现附近渡鸦设备，端到端加密同步收藏、进度与片单",
                icon = RavenIcons.Outlined.Devices,
                showChevron = true,
                onClick = navigator::openLanSync,
                modifier = Modifier.testTag("settings_lan_sync_row"),
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "反馈问题",
                subtitle = "描述问题并上传诊断日志到官网后台",
                icon = RavenIcons.Outlined.BugReport,
                showChevron = true,
                onClick = navigator::openFeedback,
                modifier = Modifier.testTag("settings_feedback_row"),
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        SettingsAboutGroup(
            title = "版本与更新",
            uiState = uiState,
            onToggleAutoUpdateCheck = actions.update.onToggleAutoUpdateCheck,
            onManualCheckUpdate = actions.update.onManualCheckUpdate,
            onOpenLicenses = { onOpenSheet(SettingsSheetKind.LICENSES) },
        )
    }
}
