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
import androidx.compose.material3.MaterialTheme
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
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun StartupSelectionAction(
    startupDefaultSiteName: String?,
    hasCustomStartupSite: Boolean,
    startupSiteMode: Boolean,
    onResetDefault: () -> Unit,
) {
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
        StartupSelectionAction(
            startupDefaultSiteName, hasCustomStartupSite, startupSiteMode, onResetDefault,
        )
    }
}
