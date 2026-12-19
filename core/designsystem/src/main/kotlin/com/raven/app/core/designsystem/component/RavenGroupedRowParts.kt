package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun GroupedRowContent(
    icon: ImageVector?,
    resolvedIconTint: Color,
    resolvedIconBg: Color,
    destructive: Boolean,
    metrics: RavenGroupedRowMetrics,
    title: String,
    subtitle: String?,
    resolvedTitleColor: Color,
    enabled: Boolean,
    subtitleMaxLines: Int,
    value: String?,
    stackValue: Boolean,
    trailingContent: (@Composable () -> Unit)?,
    showChevron: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = metrics.horizontalPadding, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            RavenGroupedRowIconBadge(icon, resolvedIconTint, resolvedIconBg, destructive, metrics.iconBadgeSize, metrics.iconSize)
            Spacer(modifier = Modifier.width(12.dp))
        }
        RavenGroupedRowLabels(title, subtitle, resolvedTitleColor, enabled, subtitleMaxLines, if (stackValue) value else null)
        RavenGroupedRowTrailing(if (stackValue) null else value, metrics, trailingContent, showChevron)
    }
}

@Composable
internal fun RavenGroupedRowTrailing(
    inlineValue: String?,
    metrics: RavenGroupedRowMetrics,
    trailingContent: (@Composable () -> Unit)?,
    showChevron: Boolean,
) {
    val colors = LocalRavenColors.current
    if (!inlineValue.isNullOrBlank()) {
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = inlineValue,
            style = MaterialTheme.typography.bodyMedium.tabular(),
            color = colors.inkSecondary,
            maxLines = 2,
            modifier = Modifier.widthIn(max = metrics.maxValueWidth),
        )
    }
    if (trailingContent != null) {
        Spacer(modifier = Modifier.width(8.dp))
        trailingContent()
    }
    if (showChevron) {
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = RavenIcons.AutoMirrored.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.inkTertiary,
            modifier = Modifier.size(metrics.chevronSize),
        )
    }
}

private val GroupedIconBadgeShape = RoundedCornerShape(9.5.dp)

@Composable
internal fun RavenGroupedRowIconBadge(
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    destructive: Boolean = false,
    badgeSize: Dp = 32.dp,
    iconSize: Dp = 18.dp,
) {
    val colors = LocalRavenColors.current
    val sheenBrush = remember {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.055f), Color.Transparent))
    }
    val rimBrush = remember(destructive, colors.error) {
        if (destructive) {
            Brush.verticalGradient(listOf(colors.error.copy(alpha = 0.42f), colors.error.copy(alpha = 0.16f)))
        } else {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.03f)))
        }
    }
    Box(
        modifier = Modifier
            .size(badgeSize)
            .clip(GroupedIconBadgeShape)
            .background(iconBg)
            .background(sheenBrush)
            .border(0.5.dp, rimBrush, GroupedIconBadgeShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
internal fun RowScope.RavenGroupedRowLabels(
    title: String,
    subtitle: String?,
    titleColor: Color,
    enabled: Boolean,
    subtitleMaxLines: Int,
    stackedValue: String? = null,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = titleColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) colors.inkSecondary else colors.inkQuaternary,
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!stackedValue.isNullOrBlank()) {
            Text(
                text = stackedValue,
                style = MaterialTheme.typography.bodyMedium.tabular(),
                color = colors.inkSecondary,
                maxLines = 2,
            )
        }
    }
}
