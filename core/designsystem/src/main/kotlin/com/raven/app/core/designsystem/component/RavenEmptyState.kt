package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.BloubMood
import com.raven.app.core.designsystem.theme.LocalRavenColors

/**
 * Centered Obsidian empty state with ambient stardust backdrop, Bloub presence, headline,
 * description, and optional CTA.
 */
@Composable
fun RavenEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = RavenIcons.Outlined.Inbox,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val isDefaultIcon = icon == RavenIcons.Outlined.Inbox

    Box(
        modifier = modifier
            .fillMaxWidth()
            .testTag("raven_empty_state"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenEmptyStatePresence(icon = icon, isDefaultIcon = isDefaultIcon)

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )

            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
            )

            if (!actionLabel.isNullOrBlank() && onActionClick != null) {
                Spacer(modifier = Modifier.height(4.dp))
                RavenPrimaryButton(
                    text = actionLabel,
                    onClick = onActionClick,
                    variant = RavenPrimaryButtonVariant.Cta,
                )
            }
        }
    }
}

@Composable
private fun RavenEmptyStatePresence(
    icon: ImageVector,
    isDefaultIcon: Boolean,
) {
    val colors = LocalRavenColors.current
    Box(contentAlignment = Alignment.Center) {
        RavenBloubPresence(
            mood = BloubMood.EMPTY,
            size = 72.dp,
            interactive = false,
        )
        if (!isDefaultIcon) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(colors.surface2)
                    .border(
                        width = 0.75.dp,
                        color = colors.lightRimTop,
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
