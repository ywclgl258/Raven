package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.ReaderColorFilter
import com.raven.app.core.model.ReaderPreferences
import kotlin.math.roundToInt

@Composable
internal fun ReaderScopeSettings(
    uiState: ReaderUiState,
    onSetPerBookOverride: (Boolean) -> Unit,
    onResetToSiteDefault: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "设置范围") {
        RavenGroupedSwitchRow(
            title = "仅对本书生效",
            subtitle = if (uiState.isPerBookOverride) {
                "修改仅保存在当前作品，不影响站点默认"
            } else {
                "当前修改将作为「${uiState.siteDisplayName}」默认阅读配置"
            },
            icon = RavenIcons.Outlined.Tune,
            checked = uiState.isPerBookOverride,
            onCheckedChange = onSetPerBookOverride,
        )
        val motionReduced = LocalMotionReduced.current
        AnimatedVisibility(
            visible = uiState.isPerBookOverride,
            enter = if (motionReduced) EnterTransition.None else expandVertically(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeIn(tween(140)),
            exit = if (motionReduced) ExitTransition.None else shrinkVertically(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeOut(tween(110)),
        ) {
            Column {
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "恢复来源默认",
                    subtitle = "清除本书独立配置并继承来源默认设置",
                    icon = RavenIcons.Outlined.RestartAlt,
                    iconTint = colors.crimson,
                    onClick = onResetToSiteDefault,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderColorSettings(
    onSelectColorFilter: (ReaderColorFilter) -> Unit,
    onColorFilterIntensityChange: (Int) -> Unit,
    prefs: ReaderPreferences,
) {
    RavenGroupedSection(title = "色彩滤镜") {
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ReaderColorFilter.entries.forEach { filter ->
                RavenFilterChip(
                    label = readerColorFilterLabel(filter),
                    selected = prefs.colorFilter == filter,
                    onClick = { onSelectColorFilter(filter) },
                )
            }
        }
        if (prefs.colorFilter != ReaderColorFilter.NONE) {
            RavenGroupedDivider()
            RavenGroupedSliderRow(
                title = "滤镜强度",
                value = prefs.colorFilterIntensity.toFloat(),
                onValueChange = { onColorFilterIntensityChange(it.roundToInt()) },
                valueLabel = "${prefs.colorFilterIntensity}%",
                valueRange = 0f..100f,
            )
        }
    }
}

@Composable
internal fun ReaderDeviceSettings(
    onBrightnessPercentChange: (Int) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onVolumeKeyPagingChange: (Boolean) -> Unit,
    onReverseVolumeKeysChange: (Boolean) -> Unit,
    prefs: ReaderPreferences,
) {
    RavenGroupedSection(title = "屏幕与物理按键") {
        val motionReduced = LocalMotionReduced.current
        val followSystemBrightness = prefs.brightnessPercent < 0
        RavenGroupedSwitchRow(
            title = "亮度跟随系统",
            icon = RavenIcons.Outlined.Brightness6,
            checked = followSystemBrightness,
            onCheckedChange = { follow ->
                onBrightnessPercentChange(if (follow) -1 else 60)
            },
        )
        AnimatedVisibility(
            visible = !followSystemBrightness,
            enter = if (motionReduced) EnterTransition.None else expandVertically(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeIn(tween(140)),
            exit = if (motionReduced) ExitTransition.None else shrinkVertically(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeOut(tween(110)),
        ) {
            Column {
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedSliderRow(
                    title = "阅读器屏幕亮度",
                    value = prefs.brightnessPercent.coerceIn(0, 100).toFloat(),
                    onValueChange = { onBrightnessPercentChange(it.roundToInt()) },
                    valueLabel = "${prefs.brightnessPercent.coerceIn(0, 100)}%",
                    valueRange = 0f..100f,
                )
            }
        }
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "阅读时保持屏幕常亮",
            icon = RavenIcons.Outlined.ScreenLockPortrait,
            checked = prefs.keepScreenOn,
            onCheckedChange = onKeepScreenOnChange,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "音量键翻页",
            subtitle = "短按翻页，长按直达首尾页",
            icon = RavenIcons.AutoMirrored.VolumeUp,
            checked = prefs.volumeKeyPaging,
            onCheckedChange = onVolumeKeyPagingChange,
        )
        AnimatedVisibility(
            visible = prefs.volumeKeyPaging,
            enter = if (motionReduced) EnterTransition.None else expandVertically(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeIn(tween(140)),
            exit = if (motionReduced) ExitTransition.None else shrinkVertically(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) + fadeOut(tween(110)),
        ) {
            Column {
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedSwitchRow(
                    title = "反转音量键方向",
                    subtitle = "音量 + 翻至下一页，音量 - 返回上一页",
                    checked = prefs.reverseVolumeKeys,
                    onCheckedChange = onReverseVolumeKeysChange,
                )
            }
        }
    }
}
