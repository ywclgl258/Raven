package com.raven.app.feature.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.ravenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenLikeBurst
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.DownloadStatus

@Composable
internal fun PlayerActionStrip(
    uiState: PlayerUiState,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenDownloadSheet: () -> Unit,
    onOpenAddBookmark: () -> Unit,
    onShareClick: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleLike: () -> Unit = {},
    onOpenCast: () -> Unit = {},
    onOpenShelfPicker: () -> Unit = {},
    onCrossSiteWorkSearch: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val downloadLabel = when {
        uiState.isLocal -> "本地"
        uiState.isOfflineDownloaded -> "已下载"
        uiState.downloadStatus == DownloadStatus.DOWNLOADING ->
            "${(uiState.downloadProgress * 100f).toInt()}%"
        uiState.downloadStatus == DownloadStatus.QUEUED -> "队列中"
        else -> "下载"
    }
    val hasCustomShelf = uiState.containingShelfIds.any { it != com.raven.app.core.model.Shelf.WATCH_LATER_ID }
    val itemModifier = Modifier.widthIn(min = 64.dp)

    // P1-V6: Horizontally scrollable pill strip (>= 64dp per item) so narrow screens never crush
    // touch targets or truncate labels, while surfacing Shelf Picker & Cross-Site Work Search directly.
    val scrollState = rememberLazyListState()
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    Box(modifier = modifier.fillMaxWidth()) {
        LazyRow(
            state = scrollState,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RavenShapes.CardShape)
                .background(colors.surface1)
                .border(0.5.dp, colors.hairline, RavenShapes.CardShape),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            playerPersonalActions(
                uiState, onToggleWatchLater, onToggleFavorite, onOpenShelfPicker, itemModifier,
                hasCustomShelf,
            )
            playerMediaActions(
                uiState, onOpenDownloadSheet, onOpenAddBookmark, onToggleLike, itemModifier,
                downloadLabel,
            )
            playerShareActions(
                uiState, onShareClick, onOpenExternalPlayers, onOpenCast, onCrossSiteWorkSearch,
                itemModifier,
            )
        }
        if (scrollState.canScrollForward) {
            Box(Modifier.matchParentSize()) {
                val fade = listOf(Color.Transparent, colors.surface1)
                Box(
                    Modifier.align(Alignment.CenterEnd).width(24.dp).fillMaxHeight()
                        .background(Brush.horizontalGradient(if (isLtr) fade else fade.asReversed())),
                )
            }
        }
    }
}

@Composable
internal fun DetailActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    feedbackEffect: RavenFeedbackEffect = RavenFeedbackEffect.TAP,
    celebrateActivation: Boolean = false,
) {
    DetailActionButton(
        label = label,
        onClick = onClick,
        modifier = modifier,
        active = active,
        enabled = enabled,
        feedbackEffect = feedbackEffect,
        celebrateActivation = celebrateActivation,
    ) { tint, iconModifier ->
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = iconModifier.size(20.dp),
        )
    }
}

@Composable
internal fun DetailActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    feedbackEffect: RavenFeedbackEffect = RavenFeedbackEffect.TAP,
    celebrateActivation: Boolean = false,
    iconContent: @Composable (tint: Color, modifier: Modifier) -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val feedback = LocalRavenFeedback.current
    val burst = rememberRavenLikeBurst(celebrateActivation && enabled)
    val iconScaleState = animateFloatAsState(
        targetValue = if (active && !celebrateActivation) 1.12f else 1.0f,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            )
        },
        label = "playerActionIconScale",
    )
    val tint by animateColorAsState(
        targetValue = when {
            !enabled -> colors.inkTertiary
            active -> colors.crimson
            else -> colors.inkPrimary
        },
        animationSpec = RavenMotion.chipColorTween(motionReduced),
        label = "playerActionIconTint",
    )

    Column(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RavenShapes.ControlShape)
            .then(
                if (enabled) {
                    Modifier
                        .ravenSpringPress()
                        .clickable(role = Role.Button) {
                            feedback.perform(feedbackEffect)
                            if (!active) burst?.play()
                            onClick()
                        }
                } else {
                    Modifier
                },
            )
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        iconContent(
            tint,
            Modifier.ravenLikeBurst(burst, colors.crimson).graphicsLayer {
                val s = iconScaleState.value
                scaleX = s
                scaleY = s
            },
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = if (active && enabled) colors.crimson else if (enabled) colors.inkSecondary else colors.inkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
