package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.MediaItem

@Composable
internal fun AudioRelatedRow(
    items: List<MediaItem>,
    onOpen: (MediaItem) -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "相关推荐",
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkSecondary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        items.take(6).forEach { item ->
            val interactionSource = remember(item.id) { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.CardShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
                    .ravenSpringPress(interactionSource = interactionSource)
                    .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onOpen(item)
                    }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RavenImage(
                    url = item.coverUrl,
                    siteId = item.siteId,
                    contentDescription = item.title,
                    modifier = Modifier
                        .size(width = 64.dp, height = 44.dp)
                        .clip(RavenShapes.SmallShape),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        item.author?.name?.takeIf { it.isNotBlank() },
                        RavenFormatters.formatDuration(item.durationSeconds).takeIf { it.isNotEmpty() },
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.inkTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
internal fun AudioWorkErrorPane(
    message: String,
    onRetry: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "重试",
                style = MaterialTheme.typography.labelLarge,
                color = colors.crimson,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .border(0.5.dp, colors.crimson.copy(alpha = 0.4f), RavenShapes.PillShape)
                    .ravenSpringPress(interactionSource = interactionSource)
                    .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onRetry()
                    }
                    .padding(horizontal = 22.dp, vertical = 10.dp),
            )
        }
    }
}
