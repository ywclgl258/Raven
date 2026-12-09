package com.raven.app.feature.player

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.model.CommentItem

@Composable
internal fun AudioWorkDescription(description: String) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    var expanded by remember { mutableStateOf(false) }
    var hasOverflow by remember(description) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
            )
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                expanded = !expanded
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layout -> if (!expanded) hasOverflow = layout.hasVisualOverflow },
        )
        if (hasOverflow || expanded) {
            Text(
                text = if (expanded) "收起简介" else "展开简介",
                style = MaterialTheme.typography.labelMedium,
                color = colors.crimsonText,
            )
        }
    }
}

@Composable
internal fun AudioCommentsSection(comments: List<CommentItem>) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "评论（${comments.size}）",
            style = MaterialTheme.typography.labelLarge.tabular(),
            color = colors.inkSecondary,
        )
        comments.take(5).forEach { comment ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .ravenCardSurface(shape = RavenShapes.ControlShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = comment.author.ifBlank { "匿名" },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    comment.timestampLabel.takeIf { it.isNotBlank() }?.let { ts ->
                        Text(
                            text = ts,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = colors.inkTertiary,
                        )
                    }
                }
                Text(
                    text = comment.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
