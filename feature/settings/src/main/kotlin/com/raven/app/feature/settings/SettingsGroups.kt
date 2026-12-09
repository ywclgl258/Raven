package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenLargeTitleHeader
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.icon.RavenIcons

internal enum class SettingsSheetKind {
    NONE,
    STARTUP_DEFAULT_SITE,
    QUALITY,
    DIAGNOSTICS,
    LICENSES,
    PIN_SETUP,
    VERIFY_DISABLE_LOCK,
    DECOY_PIN_SETUP,
    SITE_INCOGNITO,
}

internal enum class SettingsGroup(val key: String, val label: String) {
    GENERAL("section_general_appearance", "通用与外观"),
    PRIVACY("section_privacy_security", "隐私与安全"),
    PLAYBACK("section_video_playback", "视频播放"),
    READING("section_comic_photo_reading", "漫画与写真阅读"),
    STORAGE("section_download_storage_cache", "下载、存储与缓存"),
    SYNC("section_notification_background_sync", "通知与后台同步"),
    SITES("section_sites_filter_network", "站点与网络"),
    ABOUT("section_data_about", "数据与关于"),
}

internal fun LazyListScope.settingsGroup(
    group: SettingsGroup,
    visibleGroups: Set<SettingsGroup>,
    content: @Composable LazyItemScope.() -> Unit,
) {
    if (group in visibleGroups) {
        item(key = group.key) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                content()
            }
        }
    }
}

internal class SettingsListContent(
    val uiState: SettingsUiState,
    val navigator: SettingsNavigator,
    val actions: SettingsPageActions,
    val onOpenSheet: (SettingsSheetKind) -> Unit,
    val accountsExpanded: Boolean,
    val onExpandAccounts: (Boolean) -> Unit,
    val upscale: UpscaleModelRowState,
)

internal fun LazyListScope.settingsListItems(
    content: SettingsListContent,
    visibleGroups: Set<SettingsGroup>,
    compactCollapseFraction: Float,
    expanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    snackbarHost: SnackbarHostState,
) {
    if (!expanded) {
        item(key = "settings_large_title_header") {
            RavenLargeTitleHeader(
                title = "设置",
                subtitle = "渡鸦 Raven 偏好与安全中心",
                collapseFraction = compactCollapseFraction,
                topSpacerHeight = 0.dp,
                applyStatusBarsPadding = false,
            )
        }
        item(key = "settings_search_bar") {
            RavenSearchField(
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                placeholder = "搜索设置项（如 隐私、WebDAV、缓存…）",
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .testTag("settings_search_field"),
            )
        }
    }
    if (visibleGroups.isEmpty()) {
        item(key = "settings_search_empty") {
            RavenEmptyState(
                title = "未找到匹配的设置项",
                message = "尝试更换关键词，如「无痕」「PIN」「缓存」「WebDAV」或「站点」。",
                icon = RavenIcons.Outlined.Search,
                actionLabel = "清除搜索",
                onActionClick = { onSearchQueryChange("") },
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .testTag("settings_search_empty"),
            )
        }
        return
    }
    // 1. 通用与外观
    generalGroup(content.uiState, content.navigator, content.actions, content.onOpenSheet, visibleGroups)

    // 2. 隐私与安全（隐私敏感应用核心设置提权）
    privacyGroup(content.uiState, content.actions, content.onOpenSheet, visibleGroups)

    // 3–5. 视频播放 / 漫画与写真阅读 / 下载、存储与缓存
    mediaAndStorageGroups(
        content.uiState, content.navigator, content.actions, content.onOpenSheet, visibleGroups, content.upscale,
    )

    // 6. 通知与后台同步
    backgroundSyncGroup(content.uiState, content.navigator, content.actions, visibleGroups)

    // 7. 站点与网络
    sitesGroup(content, visibleGroups, snackbarHost)

    // 8. 数据与关于
    dataGroup(content.uiState, content.navigator, content.actions, content.onOpenSheet, visibleGroups)
}
