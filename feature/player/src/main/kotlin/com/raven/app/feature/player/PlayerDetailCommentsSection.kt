package com.raven.app.feature.player

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

internal fun LazyListScope.playerDetailComments(
    uiState: PlayerUiState,
    onSeekTo: (Long) -> Unit,
    colors: RavenExtendedColors,
    motionReduced: Boolean,
    maxDurationForLinks: Long?,
    commentsExpandedState: MutableState<Boolean>,
) {
    var commentsExpanded by commentsExpandedState
    if (uiState.comments.isNotEmpty()) {
        item(key = "comments_section") {
            val commentsChevronAngle = animateFloatAsState(
                targetValue = if (commentsExpanded) 180f else 0f,
                animationSpec = if (motionReduced) {
                    snap()
                } else {
                    tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
                },
                label = "playerCommentsChevronRotation",
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RavenShapes.CardShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
                    .animateContentSize(
                        animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { commentsExpanded = !commentsExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "评论 (${uiState.comments.size})",
                        style = MaterialTheme.typography.titleMedium.tabular(),
                        color = colors.inkPrimary,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (commentsExpanded) "收起" else "展开",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkSecondary,
                        )
                        Icon(
                            imageVector = RavenIcons.Outlined.ExpandMore,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .graphicsLayer { rotationZ = commentsChevronAngle.value },
                        )
                    }
                }

                val displayedComments = if (commentsExpanded) {
                    uiState.comments
                } else {
                    uiState.comments.take(2)
                }
                displayedComments.forEachIndexed { index, comment ->
                    if (index > 0) {
                        RavenGroupedDivider()
                    }
                    PlayerCommentRow(
                        comment = comment,
                        maxDurationMs = maxDurationForLinks,
                        onSeekTo = onSeekTo,
                    )
                }
            }
        }
    }
}
