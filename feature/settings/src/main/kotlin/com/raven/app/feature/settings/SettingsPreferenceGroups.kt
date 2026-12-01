package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons

/** 组 1：通用与外观 —— 启动站点、视觉与声音、标签词典；播放与阅读行为各自独立成组。 */
@Composable
internal fun SettingsGeneralGroup(
    title: String,
    uiState: SettingsUiState,
    onOpenStartupDefaultSitePicker: () -> Unit,
    onToggleReduceTransparency: (Boolean) -> Unit,
    onToggleUiSoundEffects: (Boolean) -> Unit,
    onToggleTranslateTags: (Boolean) -> Unit,
    onOpenTagDictionary: () -> Unit,
    onResetFeatureTutorials: () -> Unit,
) {
    val startupDefaultSiteLabel = uiState.settings.startupDefaultSiteId?.let { id ->
        uiState.allSites.firstOrNull { it.id == id }?.displayName ?: id.value
    } ?: "记住上次使用"

    RavenGroupedSection(
        title = title,
        footer = "减少透明效果会将 API 31+ 毛玻璃顶栏切换为高对比度暗色遮罩，适合高对比或低功耗需求。",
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
        RavenGroupedSwitchRow(
            title = "减少透明效果",
            subtitle = "关闭顶栏与悬浮条模糊效果，使用实色深曜石遮罩",
            icon = RavenIcons.Outlined.Contrast,
            checked = uiState.settings.reduceTransparency,
            onCheckedChange = onToggleReduceTransparency,
            modifier = Modifier.testTag("settings_reduce_transparency"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "交互短音效",
            subtitle = "点击按钮、切换标签与收藏时播放轻柔短音效（静音/震动模式自动关闭）",
            icon = RavenIcons.AutoMirrored.VolumeUp,
            checked = uiState.settings.uiSoundEffectsEnabled,
            onCheckedChange = onToggleUiSoundEffects,
            modifier = Modifier.testTag("settings_ui_sound_effects"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "中文标签词典翻译",
            subtitle = "结合内置、EhTagTranslation 社区与自定义译名中文化显示标签与搜索联想",
            icon = RavenIcons.Outlined.Translate,
            checked = uiState.settings.translateTags,
            onCheckedChange = onToggleTranslateTags,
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
            onClick = onResetFeatureTutorials,
            modifier = Modifier.testTag("settings_reset_tutorials_row"),
        )
    }
}
