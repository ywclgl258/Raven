@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSheetDoneAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun StartupSiteSheet(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    colors: RavenExtendedColors,
    onOpenSheet: (SettingsSheetKind) -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = { onOpenSheet(SettingsSheetKind.NONE) },
        detent = com.raven.app.core.designsystem.component.RavenSheetDetent.Large,
        title = "启动默认站点",
        subtitle = "每次冷启动进入首页时应用，不会在返回首页或配置变化时重置当前站点",
        trailingAction = {
            RavenSheetDoneAction(text = "完成", onClick = { onOpenSheet(SettingsSheetKind.NONE) })
        },
        modifier = Modifier.testTag("settings_startup_default_site_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            RavenGroupedSection {
                val rememberLastUsed = uiState.settings.startupDefaultSiteId == null
                RavenGroupedRow(
                    title = "记住上次使用",
                    subtitle = "沿用退出前最后使用的站点",
                    trailingContent = if (rememberLastUsed) {
                        {
                            Icon(
                                imageVector = RavenIcons.Outlined.Check,
                                contentDescription = "已选中",
                                tint = colors.crimson,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        actions.sync.onSelectStartupDefaultSite(null)
                        onOpenSheet(SettingsSheetKind.NONE)
                    },
                    modifier = Modifier.testTag("settings_startup_default_site_remember"),
                )
                uiState.allSites.forEach { descriptor ->
                    RavenGroupedDivider()
                    val selected = uiState.settings.startupDefaultSiteId == descriptor.id
                    RavenGroupedRow(
                        title = descriptor.displayName,
                        subtitle = descriptor.defaultHost,
                        trailingContent = if (selected) {
                            {
                                Icon(
                                    imageVector = RavenIcons.Outlined.Check,
                                    contentDescription = "已选中",
                                    tint = colors.crimson,
                                )
                            }
                        } else {
                            null
                        },
                        onClick = {
                            actions.sync.onSelectStartupDefaultSite(descriptor.id)
                            onOpenSheet(SettingsSheetKind.NONE)
                        },
                        modifier = Modifier.testTag(
                            "settings_startup_default_site_${descriptor.id.value}",
                        ),
                    )
                }
            }
        }
    }
}

@Composable
internal fun QualitySelectionSheet(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    colors: RavenExtendedColors,
    onOpenSheet: (SettingsSheetKind) -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = { onOpenSheet(SettingsSheetKind.NONE) },
        detent = com.raven.app.core.designsystem.component.RavenSheetDetent.Medium,
        title = "默认播放清晰度",
        subtitle = "若片源无对应分辨率，将自动回落至最接近画质",
        trailingAction = {
            RavenSheetDoneAction(text = "完成", onClick = { onOpenSheet(SettingsSheetKind.NONE) })
        },
        modifier = Modifier.testTag("settings_quality_sheet"),
    ) {
        RavenGroupedSection {
            SettingsFormatters.QUALITY_OPTIONS.forEachIndexed { idx, (key, label) ->
                if (idx > 0) RavenGroupedDivider()
                val selected = uiState.settings.preferredQuality.equals(key, ignoreCase = true)
                RavenGroupedRow(
                    title = label,
                    trailingContent = if (selected) {
                        {
                            Icon(
                                imageVector = RavenIcons.Outlined.Check,
                                contentDescription = "已选中",
                                tint = colors.crimson,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        actions.playback.onSelectQuality(key)
                        onOpenSheet(SettingsSheetKind.NONE)
                    },
                    modifier = Modifier.testTag("settings_quality_option_$key"),
                )
            }
        }
    }
}
