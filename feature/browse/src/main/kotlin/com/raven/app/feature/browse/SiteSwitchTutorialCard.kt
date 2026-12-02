package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonRow
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun SiteSwitchTutorialHeader(
    siteCount: Int,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(colors.crimson.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.SwapHoriz,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(18.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "切换 $siteCount 个视频/漫画/写真/音声站点",
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
            )
            Text(
                text = "点击左上角站点胶囊，可随时切换站点或置顶常用站点。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
        }

        RavenIconButton(
            onClick = onDismiss,
            modifier = Modifier.size(48.dp),
            contentDescription = "关闭提示",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Close,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * First-run non-blocking site switch coachmark anchored near [RavenSiteSwitcherPill].
 */
@Composable
internal fun SiteSwitchTutorialCard(
    siteCount: Int,
    onOpenSwitcher: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.rimHighlight, RavenShapes.CardShape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("home_site_switch_tutorial_card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SiteSwitchTutorialHeader(siteCount, onDismiss)

        RavenButtonRow(
            secondary = { buttonModifier ->
                RavenTextButton(
                    text = "知道了",
                    onClick = onDismiss,
                    modifier = buttonModifier.testTag("tutorial_dismiss_button"),
                    size = RavenButtonSize.Small,
                    tone = RavenTextButtonTone.Neutral,
                    maxLines = 2,
                )
            },
            primary = { buttonModifier ->
                RavenPrimaryButton(
                    text = "打开站点列表",
                    onClick = onOpenSwitcher,
                    modifier = buttonModifier.testTag("tutorial_open_switcher_button"),
                    size = RavenButtonSize.Small,
                    variant = RavenPrimaryButtonVariant.Cta,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    maxLines = 2,
                )
            },
        )
    }
}
