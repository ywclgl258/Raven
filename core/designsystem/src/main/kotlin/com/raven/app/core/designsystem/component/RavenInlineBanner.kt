package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * Unified Obsidian inline banner (`ControlShape`, `Surface`/tinted fill, `0.5dp` hairline rim)
 * for non-blocking feedback: action results, import status, security reminders, and errors.
 *
 * Compact single-line notices should prefer [RavenCompactBanner]; multi-line callouts with an
 * optional title or trailing action slot should use this component directly.
 */
@Composable
fun RavenInlineBanner(
    message: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    tone: RavenStatusTone = RavenStatusTone.NEUTRAL,
    icon: ImageVector? = null,
    announceChanges: Boolean = false,
    messageMaxLines: Int = 3,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val accent = accentFor(tone)
    val container = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.surface2
        else -> accent.copy(alpha = 0.12f)
    }
    val borderColor = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.hairline
        else -> accent.copy(alpha = 0.30f)
    }
    val resolvedIcon = icon ?: when (tone) {
        RavenStatusTone.SUCCESS -> RavenIcons.Outlined.CheckCircle
        RavenStatusTone.WARNING -> RavenIcons.Outlined.WarningAmber
        RavenStatusTone.ERROR -> RavenIcons.Outlined.ErrorOutline
        else -> RavenIcons.Outlined.Info
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(container)
            .border(0.5.dp, borderColor, RavenShapes.CardShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = resolvedIcon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(18.dp),
            )
            BannerTextContent(
                title = title,
                message = message,
                messageMaxLines = messageMaxLines,
                announceChanges = announceChanges,
                titleColor = colors.inkPrimary,
                bodyColor = colors.inkSecondary,
            )
        }
        if (action != null) {
            action()
        }
    }
}

@Composable
private fun RowScope.BannerTextContent(
    title: String?,
    message: String,
    messageMaxLines: Int,
    announceChanges: Boolean,
    titleColor: Color,
    bodyColor: Color,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .then(
                if (announceChanges) {
                    Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                } else {
                    Modifier
                },
            ),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = titleColor,
            )
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = bodyColor,
            maxLines = messageMaxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Compact single-row inline banner for transient action feedback and inline correction hints.
 * Dismissal and optional inline action are owned by the caller via the trailing slots, keeping
 * the component itself stateless.
 */
@Composable
fun RavenCompactBanner(
    message: String,
    modifier: Modifier = Modifier,
    tone: RavenStatusTone = RavenStatusTone.NEUTRAL,
    icon: ImageVector? = null,
    messageMaxLines: Int = 2,
    messageColor: androidx.compose.ui.graphics.Color? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val accent = accentFor(tone)
    val container = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.surface2
        else -> accent.copy(alpha = 0.12f)
    }
    val borderColor = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.hairline
        else -> accent.copy(alpha = 0.30f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(container)
            .border(0.5.dp, borderColor, RavenShapes.ControlShape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = messageColor ?: colors.inkPrimary,
            maxLines = messageMaxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            trailing()
        }
    }
}

@Composable
private fun accentFor(tone: RavenStatusTone) = when (tone) {
    RavenStatusTone.NEUTRAL -> LocalRavenColors.current.inkSecondary
    RavenStatusTone.ACCENT -> LocalRavenColors.current.crimson
    RavenStatusTone.SUCCESS -> LocalRavenColors.current.success
    RavenStatusTone.WARNING -> LocalRavenColors.current.warning
    RavenStatusTone.ERROR -> LocalRavenColors.current.error
}
