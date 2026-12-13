package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun SettingsListContent.StartupRows() {
    val startupDefaultSiteLabel = uiState.settings.startupDefaultSiteId?.let { id ->
        uiState.allSites.firstOrNull { it.id == id }?.displayName ?: id.value
    } ?: "记住上次使用"
    RavenGroupedRow(
        title = "启动默认站点",
        subtitle = startupDefaultSiteLabel,
        icon = RavenIcons.Outlined.Home,
        showChevron = true,
        onClick = { onOpenSheet(SettingsSheetKind.STARTUP_DEFAULT_SITE) },
        modifier = Modifier.testTag("settings_startup_default_site_row"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = stringResource(R.string.settings_reset_tutorials),
        subtitle = "重新显示首页、详情、阅读器与鸦巢的初次使用说明",
        icon = RavenIcons.Outlined.AutoStories,
        showChevron = true,
        onClick = actions.appearance.onResetFeatureTutorials,
        modifier = Modifier.testTag("settings_reset_tutorials_row"),
    )
}

@Composable
internal fun SettingsListContent.TranslationRows() {
    RavenGroupedSwitchRow(
        title = stringResource(R.string.settings_translate_tags),
        subtitle = stringResource(R.string.settings_translate_hint),
        icon = RavenIcons.Outlined.Translate,
        checked = uiState.settings.translateTags,
        onCheckedChange = actions.reader.onToggleTranslateTags,
        modifier = Modifier.testTag("settings_translate_tags"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    val dictStats = uiState.tagDictionaryStats
    val totalDictCount = dictStats.builtInCount + dictStats.communityCount + dictStats.customCount
    RavenGroupedRow(
        title = "标签中文词典",
        subtitle = "内置 ${dictStats.builtInCount} · 社区 ${dictStats.communityCount} · 自定义 ${dictStats.customCount}\n同步 40,000+ 社区中文词库并管理自定义标签译名",
        value = "$totalDictCount 条",
        icon = RavenIcons.Outlined.AutoStories,
        showChevron = true,
        onClick = navigator::openTagDictionary,
        modifier = Modifier.testTag("settings_tag_dictionary_row"),
    )
}

@Composable
internal fun GeneralExperienceSwitches(
    uiState: SettingsUiState,
    actions: SettingsPageActions,
) {
    RavenGroupedSwitchRow(
        title = "减少透明效果",
        subtitle = "降低顶栏与悬浮条的透明度",
        icon = RavenIcons.Outlined.Contrast,
        checked = uiState.settings.reduceTransparency,
        onCheckedChange = actions.privacy.onToggleReduceTransparency,
        modifier = Modifier.testTag("settings_reduce_transparency"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "减弱动效",
        subtitle = stringResource(R.string.settings_motion_hint),
        icon = RavenIcons.Outlined.AutoMode,
        checked = uiState.settings.reduceMotion,
        onCheckedChange = actions.playback.onToggleReduceMotion,
        modifier = Modifier.testTag("settings_reduce_motion"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "触感反馈",
        subtitle = stringResource(R.string.settings_haptic_hint),
        icon = RavenIcons.Outlined.TouchApp,
        checked = uiState.settings.hapticFeedbackEnabled,
        onCheckedChange = actions.playback.onToggleHapticFeedback,
        modifier = Modifier.testTag("settings_haptic_feedback"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "交互短音效",
        subtitle = stringResource(R.string.settings_sounds_hint),
        icon = RavenIcons.AutoMirrored.VolumeUp,
        checked = uiState.settings.uiSoundEffectsEnabled,
        onCheckedChange = actions.appearance.onToggleUiSoundEffects,
        modifier = Modifier.testTag("settings_ui_sound_effects"),
    )
}
