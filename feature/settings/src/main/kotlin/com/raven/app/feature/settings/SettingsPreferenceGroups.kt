package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons

/** 组 1：通用与外观 —— 启动站点、视觉动效与触感、标签词典；播放与阅读行为各自独立成组。 */
@Composable
internal fun SettingsGeneralGroup(
    title: String,
    uiState: SettingsUiState,
    actions: SettingsPageActions,
    onOpenStartupDefaultSitePicker: () -> Unit,
    onOpenTagDictionary: () -> Unit,
) {
    val startupDefaultSiteLabel = uiState.settings.startupDefaultSiteId?.let { id ->
        uiState.allSites.firstOrNull { it.id == id }?.displayName ?: id.value
    } ?: "记住上次使用"

    RavenGroupedSection(
        title = title,
        footer = "减少透明效果与减弱动效可提升可读性并降低功耗，且与触感反馈互不干扰。",
    ) {
        RavenGroupedRow(
            title = "启动默认站点",
            subtitle = startupDefaultSiteLabel,
            icon = RavenIcons.Outlined.Home,
            showChevron = true,
            onClick = onOpenStartupDefaultSitePicker,
            modifier = Modifier.testTag("settings_startup_default_site_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        GeneralExperienceSwitches(uiState = uiState, actions = actions)
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "中文标签词典翻译",
            subtitle = "结合内置、EhTagTranslation 社区与自定义译名中文化显示标签与搜索联想",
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
            onClick = onOpenTagDictionary,
            modifier = Modifier.testTag("settings_tag_dictionary_row"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "重置功能新手引导",
            subtitle = "重新显示首页、详情、阅读器与鸦巢的初次使用说明",
            icon = RavenIcons.Outlined.AutoStories,
            showChevron = true,
            onClick = actions.appearance.onResetFeatureTutorials,
            modifier = Modifier.testTag("settings_reset_tutorials_row"),
        )
    }
}

@Composable
private fun GeneralExperienceSwitches(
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
        subtitle = "关闭视差、呼吸灯与装饰性过渡动效，不影响触感反馈",
        icon = RavenIcons.Outlined.AutoMode,
        checked = uiState.settings.reduceMotion,
        onCheckedChange = actions.playback.onToggleReduceMotion,
        modifier = Modifier.testTag("settings_reduce_motion"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "触感反馈",
        subtitle = "点击、切换与长按时提供轻盈震动反馈，独立于减弱动效开关",
        icon = RavenIcons.Outlined.TouchApp,
        checked = uiState.settings.hapticFeedbackEnabled,
        onCheckedChange = actions.playback.onToggleHapticFeedback,
        modifier = Modifier.testTag("settings_haptic_feedback"),
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedSwitchRow(
        title = "交互短音效",
        subtitle = "点击按钮、切换标签与收藏时播放轻柔短音效（静音/震动模式自动关闭）",
        icon = RavenIcons.AutoMirrored.VolumeUp,
        checked = uiState.settings.uiSoundEffectsEnabled,
        onCheckedChange = actions.appearance.onToggleUiSoundEffects,
        modifier = Modifier.testTag("settings_ui_sound_effects"),
    )
}
