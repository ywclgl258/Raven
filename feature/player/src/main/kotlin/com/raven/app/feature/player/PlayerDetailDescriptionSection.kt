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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes

internal fun LazyListScope.playerDetailDescription(
    uiState: PlayerUiState,
    onSeekTo: (Long) -> Unit,
    colors: RavenExtendedColors,
    motionReduced: Boolean,
    maxDurationForLinks: Long?,
    descriptionExpandedState: MutableState<Boolean>,
) {
    var descriptionExpanded by descriptionExpandedState
    // 4. Expandable Description with clickable TimestampText
    val description = uiState.detail?.description?.trim().orEmpty()
    if (description.isNotEmpty()) {
        item(key = "description_card") {
            val descChevronAngle = animateFloatAsState(
                targetValue = if (descriptionExpanded) 180f else 0f,
                animationSpec = if (motionReduced) {
                    snap()
                } else {
                    tween(durationMillis = RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)
                },
                label = "playerDescChevronRotation",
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
                    .clickable { descriptionExpanded = !descriptionExpanded }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "简介",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.inkPrimary,
                    )
                    Icon(
                        imageVector = RavenIcons.Outlined.ExpandMore,
                        contentDescription = if (descriptionExpanded) "收起简介" else "展开简介",
                        tint = colors.inkSecondary,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = descChevronAngle.value },
                    )
                }
                TimestampText(
                    text = description,
                    maxDurationMs = maxDurationForLinks,
                    onSeekTo = onSeekTo,
                    maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
