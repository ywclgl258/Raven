package com.raven.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.RAVEN_AMBIENT_MICRO_TARGET_FPS
import com.raven.app.core.designsystem.motion.rememberRavenAmbientTime
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenWindowClass
import com.raven.app.core.designsystem.theme.ambientHeroGlow
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.rememberRavenWindowClass
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.RavenRoute
import kotlin.math.sin

private val AUDIO_MINI_BAR_MAX_WIDTH = 560.dp
private const val AUDIO_MINI_BAR_PRESSED_SCALE = 0.98f
private const val AUDIO_MINI_BAR_AMBIENT_GLOW_ALPHA = 0.13f
private const val AUDIO_MINI_BAR_BREATHE_SPEED = 1.4f

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AudioMiniBarCapsule(
    presentation: AudioMiniBarPresentation,
    playback: State<AudioPlaybackState?>,
    applyNavigationBarsPadding: Boolean,
    onExpand: () -> Unit,
    onOpen: (RavenRoute.AudioWork) -> Unit,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val reduceTransparency = LocalReduceTransparency.current
    val windowClass = rememberRavenWindowClass()
    val isExpandedLayout = windowClass != RavenWindowClass.COMPACT
    val containerShape = if (isExpandedLayout) RavenShapes.ButtonShape else RavenShapes.CardShape
    val capsuleInteraction = remember { MutableInteractionSource() }
    val route = remember(presentation) {
        RavenRoute.AudioWork(
            siteId = presentation.siteId.value,
            mediaId = presentation.mediaId,
            url = presentation.workUrl,
            title = presentation.title,
            coverUrl = presentation.coverUrl,
            queueToken = presentation.queueToken,
        )
    }
    val horizontalInset = if (isExpandedLayout) 16.dp else 10.dp
    val bottomInset = when {
        isExpandedLayout -> 10.dp
        applyNavigationBarsPadding -> 8.dp
        else -> 6.dp
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applyNavigationBarsPadding) Modifier.navigationBarsPadding() else Modifier)
            .padding(start = horizontalInset, end = horizontalInset, top = 4.dp, bottom = bottomInset),
        contentAlignment = Alignment.Center,
    ) {
        RavenFrostedBox(
            modifier = Modifier
                .then(if (isExpandedLayout) Modifier.widthIn(max = AUDIO_MINI_BAR_MAX_WIDTH) else Modifier)
                .fillMaxWidth()
                .shadow(
                    elevation = 14.dp,
                    shape = containerShape,
                    ambientColor = Color.Black.copy(alpha = 0.40f),
                    spotColor = Color.Black.copy(alpha = 0.45f),
                )
                .ravenSpringPress(
                    interactionSource = capsuleInteraction,
                    pressedScale = AUDIO_MINI_BAR_PRESSED_SCALE,
                )
                .ravenInteractiveLight(
                    interactionSource = capsuleInteraction,
                    shape = containerShape,
                )
                .combinedClickable(
                    interactionSource = capsuleInteraction,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = "打开音声快速控制",
                    onLongClickLabel = "打开音声作品详情",
                    onLongClick = {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onOpen(route)
                    },
                ) {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onExpand()
                },
            shape = containerShape,
            reduceTransparency = reduceTransparency,
            borderColor = colors.hairline,
            tier = RavenMaterialTier.THIN,
        ) {
            if (!reduceTransparency) MiniBarGlow(presentation.isPlaying)
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!reduceTransparency) MiniBarHighlight()
                AudioMiniBarContentRow(
                    presentation = presentation,
                    onTogglePlayPause = onTogglePlayPause,
                    onStop = onStop,
                )
                AudioMiniBarProgressStrip(playback)
            }
        }
    }
}

@Composable
private fun BoxScope.MiniBarGlow(isPlaying: Boolean) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val ambientTime = rememberRavenAmbientTime(
        enabled = isPlaying,
        targetFps = RAVEN_AMBIENT_MICRO_TARGET_FPS,
    )
    Box(
        modifier = Modifier
            .matchParentSize()
            .graphicsLayer {
                val breathe = if (isPlaying && !motionReduced) {
                    0.5f + 0.5f * sin(ambientTime.value * AUDIO_MINI_BAR_BREATHE_SPEED)
                } else {
                    0.45f
                }
                alpha = 0.55f + 0.45f * breathe
            }
            .ambientHeroGlow(
                tint = colors.crimson,
                alpha = AUDIO_MINI_BAR_AMBIENT_GLOW_ALPHA,
            ),
    )
}

@Composable
private fun MiniBarHighlight() {
    val colors = LocalRavenColors.current
    val topSpecularRim = remember(colors.lightRimTop) {
        Brush.horizontalGradient(
            colors = listOf(Color.Transparent, colors.lightRimTop, Color.Transparent),
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(topSpecularRim),
    )
}
