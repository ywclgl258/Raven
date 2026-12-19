package com.raven.app.shared.designsystem.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalMotionReduced
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing

/** Canonical HarmonyOS v5.0 loading indicator with optional caption. */
@Composable
fun RavenLoadingIndicator(
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier.padding(RavenSpacing.GridRow),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        CircularProgressIndicator(
            color = colors.brand,
            trackColor = colors.surface3,
            strokeWidth = 3.dp,
            modifier = Modifier.size(32.dp),
        )
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
        }
    }
}

/**
 * Shimmer skeleton box honoring [LocalMotionReduced] (renders static `shimmerBase` when reduced).
 */
@Composable
fun RavenShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = RavenShapes.CardShape,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    if (motionReduced) {
        Box(modifier = modifier.clip(shape).background(colors.shimmerBase))
        return
    }
    val transition = rememberInfiniteTransition(label = "ravenShimmer")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ravenShimmerShift",
    )
    val brush = Brush.linearGradient(
        colors = listOf(colors.shimmerBase, colors.shimmerHighlight, colors.shimmerBase),
        start = Offset(shift - 300f, 0f),
        end = Offset(shift, 220f),
    )
    Box(modifier = modifier.clip(shape).background(brush))
}

/** Canonical HarmonyOS v5.0 empty state with optional icon and primary CTA. */
@Composable
fun RavenEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = RavenIcons.Folder,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = RavenSpacing.Section, vertical = RavenSpacing.ScreenTop),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        RavenIcon(imageVector = icon, contentDescription = null, tint = colors.inkTertiary, size = 40.dp)
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            RavenPrimaryButton(text = actionLabel, onClick = onAction)
        }
    }
}

/** Canonical HarmonyOS v5.0 recoverable error state with retry action. */
@Composable
fun RavenErrorState(
    title: String,
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryLabel: String = "重试",
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = RavenSpacing.Section, vertical = RavenSpacing.ScreenTop),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        RavenIcon(imageVector = RavenIcons.Warning, contentDescription = null, tint = colors.error, size = 40.dp)
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
        )
        RavenSecondaryButton(text = retryLabel, onClick = onRetry)
    }
}

/** Canonical HarmonyOS v5.0 section header with optional subtitle and trailing text action. */
@Composable
fun RavenSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.TextTight),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
        }
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            RavenTextButton(text = actionLabel, onClick = onAction)
        }
    }
}
