package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenMorphToggleIcon
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

/**
 * Setting rows shown above the grouped site list in the site switcher: usage-based ordering and
 * the APP startup-site picker. Extracted from `SiteSwitcherSheet.kt` to keep that file focused on
 * the sheet layout and site grid.
 */

/** Toggle row that switches site ordering between usage frequency and the manual registry order. */
@Composable
internal fun SiteOrderingModeRow(
    dynamicSiteSorting: Boolean,
    pinnedCount: Int,
    onDynamicSiteSortingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RavenShapes.ControlShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .toggleable(
                value = dynamicSiteSorting,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
                onValueChange = { next ->
                    feedback.perform(
                        if (next) RavenFeedbackEffect.TOGGLE_ON else RavenFeedbackEffect.TOGGLE_OFF,
                    )
                    onDynamicSiteSortingChange(next)
                },
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("site_switcher_dynamic_sorting_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.SwapVert,
            contentDescription = null,
            tint = colors.inkSecondary,
            modifier = Modifier.size(18.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "按使用频率排序",
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (dynamicSiteSorting) {
                    "常打开的站点自动排在前面"
                } else if (pinnedCount > 1) {
                    "按手动顺序固定展示 · 常用站点可长按拖动排序"
                } else {
                    "按站点注册顺序固定展示"
                },
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = dynamicSiteSorting,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.inkPrimary,
                checkedTrackColor = colors.crimson,
                checkedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                uncheckedThumbColor = colors.inkSecondary,
                uncheckedTrackColor = colors.surface3,
                uncheckedBorderColor = colors.outlineSubtle,
            ),
        )
    }
}

/** Row that enters startup-site picking mode and shows/resets the configured startup site. */
@Composable
internal fun StartupDefaultSiteActionBar(
    startupDefaultSiteName: String?,
    hasCustomStartupSite: Boolean,
    startupSiteMode: Boolean,
    onToggleMode: () -> Unit,
    onResetDefault: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val containerColor = if (startupSiteMode) colors.surface3 else colors.surface1
    val borderColor = if (startupSiteMode) colors.crimson.copy(alpha = 0.72f) else colors.hairline

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RavenShapes.ControlShape)
            .background(containerColor)
            .border(
                width = if (startupSiteMode) 1.dp else 0.5.dp,
                color = borderColor,
                shape = RavenShapes.ControlShape,
            )
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onToggleMode,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("site_switcher_startup_site_button"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val startupActive = startupSiteMode || hasCustomStartupSite
        RavenMorphToggleIcon(
            active = startupActive,
            activeGlyph = RavenMorphIcons.HomeActive,
            inactiveGlyph = RavenMorphIcons.HomeOutline,
            activeTint = colors.crimson,
            inactiveTint = colors.inkSecondary,
            size = 18.dp,
            springPreset = MorphSpringPreset.SNAPPY,
            scaleKick = false,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "设置APP启动页",
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (startupDefaultSiteName != null) {
                    "当前：$startupDefaultSiteName"
                } else {
                    "当前：记住上次打开"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (startupDefaultSiteName != null) colors.inkSecondary else colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (startupSiteMode && hasCustomStartupSite) {
            RavenTextButton(
                text = "恢复默认",
                onClick = onResetDefault,
                modifier = Modifier.testTag("site_switcher_startup_reset_button"),
                size = RavenButtonSize.Small,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            )
        } else if (startupSiteMode) {
            RavenStatusPill(text = "请选择站点", tone = RavenStatusTone.ACCENT)
        } else {
            RavenStatusPill(
                text = startupDefaultSiteName ?: "选择站点",
                tone = if (hasCustomStartupSite) RavenStatusTone.ACCENT else RavenStatusTone.NEUTRAL,
            )
        }
    }
}

/** Optional Boss Key toggle row for blurring covers from the site switcher. */
@Composable
internal fun SafeCoverModeSwitcherRow(
    safeCoverMode: Boolean,
    onToggleSafeCoverMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RavenShapes.ControlShape)
            .background(if (safeCoverMode) colors.surface3 else colors.surface1)
            .border(
                width = if (safeCoverMode) 1.dp else 0.5.dp,
                color = if (safeCoverMode) colors.crimson.copy(alpha = 0.72f) else colors.hairline,
                shape = RavenShapes.ControlShape,
            )
            .toggleable(
                value = safeCoverMode,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
                onValueChange = { next ->
                    feedback.perform(
                        if (next) RavenFeedbackEffect.TOGGLE_ON else RavenFeedbackEffect.TOGGLE_OFF,
                    )
                    onToggleSafeCoverMode()
                },
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("site_switcher_safe_cover_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (safeCoverMode) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
            contentDescription = null,
            tint = if (safeCoverMode) colors.crimson else colors.inkSecondary,
            modifier = Modifier.size(18.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "一键封面模糊（Boss Key）",
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (safeCoverMode) "已开启安全封面模糊，点此恢复清晰封面" else "快速模糊列表与首页封面，防止旁人误瞥",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = safeCoverMode,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.inkPrimary,
                checkedTrackColor = colors.crimson,
                checkedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                uncheckedThumbColor = colors.inkSecondary,
                uncheckedTrackColor = colors.surface3,
                uncheckedBorderColor = colors.outlineSubtle,
            ),
        )
    }
}
