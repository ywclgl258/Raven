package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenLargeTitleHeader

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
    PLAYBACK("section_video_playback", "视频播放"),
    READING("section_comic_photo_reading", "漫画与写真阅读"),
    STORAGE("section_download_storage_cache", "下载、存储与缓存"),
    SYNC("section_notification_background_sync", "通知与后台同步"),
    SITES("section_sites_filter_network", "站点、过滤与网络"),
    PRIVACY("section_privacy_security", "隐私与安全"),
    ABOUT("section_data_about", "数据与关于"),
}

internal fun LazyListScope.settingsGroup(
    group: SettingsGroup,
    selectedGroup: SettingsGroup?,
    content: @Composable LazyItemScope.() -> Unit,
) {
    if (selectedGroup == null || selectedGroup == group) {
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
)

internal fun LazyListScope.settingsListItems(
    content: SettingsListContent,
    groupFilter: SettingsGroup?,
    compactCollapseFraction: Float,
    expanded: Boolean,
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
    }
    // 1. 通用与外观
    preferenceGroups(content.uiState, content.navigator, content.actions, content.onOpenSheet, groupFilter)

    // 5. 通知与后台同步
    backgroundSyncGroup(content.uiState, content.navigator, content.actions, groupFilter)

    // 6. 站点、过滤与网络
    sitesGroup(content, groupFilter, snackbarHost)

    // 7. 隐私与安全
    privacyGroup(content.uiState, content.actions, content.onOpenSheet, groupFilter)

    // 8. 数据与关于
    dataGroup(content.uiState, content.navigator, content.actions, content.onOpenSheet, groupFilter)
}
