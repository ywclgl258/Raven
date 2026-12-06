package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SiteId

private val ContinueThumbWidth = 118.dp
private val ContinueThumbHeight = 68.dp

/**
 * Stateless continue-watching media row (`118 x 68dp` thumbnail, title, `tnum` remaining time,
 * `2.5dp` Raven Crimson resume bar, and a separate `48dp` remove button that never overlaps
 * the progress bar).
 */
@Composable
fun RavenContinueWatchingRow(
    title: String,
    remainingTimeLabel: String,
    progressFraction: Float,
    onClick: () -> Unit,
    onRemoveClick: () -> Unit,
    modifier: Modifier = Modifier,
    thumbnailUrl: String? = null,
    siteId: String = "",
    removeContentDescription: String = "移除继续观看",
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val resolvedSiteId = remember(siteId) { siteId.takeIf { it.isNotBlank() }?.let(SiteId::of) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .ravenSpringPress(interactionSource = interactionSource)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onClick()
                    },
                ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ContinueWatchingThumbnail(
                thumbnailUrl = thumbnailUrl,
                siteId = resolvedSiteId,
                progressFraction = progressFraction,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = remainingTimeLabel,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        RavenIconButton(
            icon = RavenIcons.Outlined.Close,
            contentDescription = removeContentDescription,
            onClick = onRemoveClick,
            tint = colors.inkSecondary,
            iconSize = 18.dp,
        )
    }
}

@Composable
private fun ContinueWatchingThumbnail(
    thumbnailUrl: String?,
    siteId: SiteId?,
    progressFraction: Float,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .width(ContinueThumbWidth)
            .height(ContinueThumbHeight)
            .clip(RavenShapes.ControlShape)
            .background(colors.surface2),
    ) {
        RavenImage(
            url = thumbnailUrl.orEmpty(),
            siteId = siteId,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        RavenCrimsonProgressBar(
            fraction = progressFraction,
            trackHeight = 2.5.dp,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        )
        Box(modifier = Modifier.fillMaxSize().border(0.5.dp, colors.hairline, RavenShapes.ControlShape))
    }
}
