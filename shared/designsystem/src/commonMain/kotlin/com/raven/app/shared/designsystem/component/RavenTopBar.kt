package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenGlassVariant
import com.raven.app.shared.designsystem.theme.RavenMaterialTier
import com.raven.app.shared.designsystem.theme.RavenSpacing

/**
 * Canonical HarmonyOS v5.0 top bar for mobile and desktop windows.
 * Uses opaque `canvas` by default; enables [frosted] only when floating over scrolling content.
 */
@Composable
fun RavenTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigationIcon: ImageVector? = null,
    onNavigationClick: (() -> Unit)? = null,
    navigationDescription: String? = null,
    frosted: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val surfaceModifier = if (frosted) {
        modifier
            .fillMaxWidth()
            .ravenFrostedSurface(
                shape = RectangleShape,
                variant = RavenGlassVariant.Regular,
                tier = RavenMaterialTier.THICK,
                borderWidth = 0.dp,
            )
    } else {
        modifier
            .fillMaxWidth()
            .background(colors.canvas)
    }

    Row(
        modifier = surfaceModifier
            .heightIn(min = 56.dp)
            .padding(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (navigationIcon != null && onNavigationClick != null) {
            RavenIconButton(
                icon = navigationIcon,
                contentDescription = navigationDescription,
                onClick = onNavigationClick,
            )
            Spacer(Modifier.width(RavenSpacing.Tight))
        } else {
            Spacer(Modifier.width(RavenSpacing.Inline))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}
