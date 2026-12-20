package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor

/**
 * Compact site-switcher pill displaying a subtle [MediaKind] indicator, the active site's
 * [SiteDescriptor.shortName], and a dropdown chevron inside a guaranteed `>= 48dp` touch target.
 */
@Composable
fun RavenSiteSwitcherPill(
    site: SiteDescriptor,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
) {
    RavenSiteSwitcherPill(
        shortName = site.shortName,
        mediaKind = site.primaryKind,
        onClick = onClick,
        modifier = modifier,
        frosted = frosted,
    )
}

/**
 * String-based overload of [RavenSiteSwitcherPill] for lightweight states or previews.
 */
@Composable
fun RavenSiteSwitcherPill(
    shortName: String,
    mediaKind: MediaKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    frosted: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val kindIcon = siteKindIcon(mediaKind)
    val kindDotColor by animateColorAsState(
        targetValue = siteKindDotColor(mediaKind, colors),
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(
                durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS,
                easing = RavenMotion.HarmonyDecelerationEasing,
            )
        },
        label = "ravenSiteSwitcherKindDotColor",
    )
    val kindLabel = siteKindLabel(mediaKind)

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .ravenSpringPress(interactionSource = interactionSource)
            .semantics { contentDescription = "切换站点：$shortName（$kindLabel）" }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                },
            )
            .testTag("raven_site_switcher_pill"),
        contentAlignment = Alignment.CenterStart,
    ) {
        SiteSwitcherPillSurface(
            frosted = frosted,
            reduceTransparency = reduceTransparency,
            isFocused = isFocused,
            interactionSource = interactionSource,
            colors = colors,
        ) {
            SiteSwitcherPillContent(
                shortName = shortName,
                kindIcon = kindIcon,
                kindDotColor = kindDotColor,
                colors = colors,
            )
        }
    }
}


private fun siteKindIcon(kind: MediaKind): ImageVector = when (kind) {
    MediaKind.VIDEO -> RavenIcons.Outlined.Movie
    MediaKind.COMIC, MediaKind.SERIAL_COMIC -> RavenIcons.Outlined.AutoStories
    MediaKind.NOVEL -> RavenIcons.Outlined.MenuBook
    MediaKind.PHOTO -> RavenIcons.Outlined.PhotoLibrary
    MediaKind.AUDIO -> RavenIcons.Outlined.Headphones
}

private fun siteKindDotColor(kind: MediaKind, colors: com.raven.app.core.designsystem.theme.RavenExtendedColors) = when (kind) {
    MediaKind.VIDEO, MediaKind.AUDIO -> colors.crimson
    MediaKind.COMIC, MediaKind.SERIAL_COMIC, MediaKind.NOVEL -> colors.inkPrimary
    MediaKind.PHOTO -> colors.inkSecondary
}

private fun siteKindLabel(kind: MediaKind): String = when (kind) {
    MediaKind.VIDEO -> "视频站点"
    MediaKind.COMIC -> "漫画站点"
    MediaKind.SERIAL_COMIC -> "连载漫画站点"
    MediaKind.PHOTO -> "写真站点"
    MediaKind.AUDIO -> "音声站点"
    MediaKind.NOVEL -> "轻小说站点"
}
