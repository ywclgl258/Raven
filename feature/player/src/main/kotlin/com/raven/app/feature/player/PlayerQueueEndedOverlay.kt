package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle

@Composable
internal fun PlayerQueueEndedOverlay(
    queue: PlayerQueueUiState,
    onConfirmNext: () -> Unit,
    onEndQueue: () -> Unit,
    onOpenQueue: () -> Unit,
    onCancelAutoContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val nextItem = queue.nextItem
    if (nextItem == null && !queue.hasNext) return
    val nextTitle = nextItem?.title ?: if (queue.shuffle) "随机播放下一项" else "播放队列首项"
    val nextPosition = nextItem?.let { item ->
        queue.items.indexOfFirst { it.compositeKey == item.compositeKey }
    }?.takeIf { it >= 0 }?.plus(1) ?: (queue.currentIndex + 2)

    RavenFrostedBox(
        shape = RavenShapes.CardShape,
        reduceTransparency = reduceTransparency,
        borderColor = colors.rimHighlight,
        modifier = modifier.padding(horizontal = 24.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "队列下一项 ($nextPosition / ${queue.totalCount})",
                style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                color = colors.crimson,
            )
            Text(
                text = nextTitle,
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenPrimaryButton(
                    text = if (queue.autoContinueCountdownActive) {
                            "立即播放 (${queue.autoContinueRemainingSeconds}s)"
                        } else {
                            "立即播放"
                        },
                    onClick = onConfirmNext,
                    variant = RavenPrimaryButtonVariant.Cta,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    leadingIcon = RavenIcons.Filled.SkipNext,
                    maxLines = 2,
                )
                RavenSecondaryButton(
                    text = if (queue.autoContinueCountdownActive) "取消连播" else "结束队列",
                    onClick = if (queue.autoContinueCountdownActive) onCancelAutoContinue else onEndQueue,
                    variant = RavenSecondaryButtonVariant.Surface2,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    leadingIcon = RavenIcons.Outlined.Close,
                    maxLines = 2,
                )
            }
            RavenSecondaryButton(
                text = "播放队列 · ${queue.currentIndex + 1}/${queue.totalCount} · 剩余 ${queue.remainingCount} 项",
                onClick = onOpenQueue,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 2,
            )
        }
    }
}
