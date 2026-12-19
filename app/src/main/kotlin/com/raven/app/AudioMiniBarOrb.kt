package com.raven.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.RavenRoute

internal val AUDIO_MINI_BAR_ORB_SIZE = 56.dp
private val AUDIO_MINI_BAR_ORB_SHADOW = 12.dp
private val AUDIO_MINI_BAR_ORB_GLYPH_SIZE = 20.dp
private val AUDIO_MINI_BAR_ORB_BUFFER_RING_SIZE = 40.dp
private val AUDIO_MINI_BAR_ORB_EDGE_INSET = 18.dp
private val AUDIO_MINI_BAR_RING_STROKE = 2.dp

/** 无障碍朗读文案：明确说明该悬浮球会打开音声播放控制。 */
internal const val AUDIO_MINI_BAR_ORB_DESCRIPTION = "打开音声播放控制"

/**
 * 左下角悬浮音声播放球（黑胶封面进度球）：点击展开玻璃快速控制面板，长按进入完整作品详情页。
 * 播放中展示声波图标，暂停时展示播放图标，外圈以绯红细环指示当前轨进度。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AudioMiniBarOrb(
    presentation: AudioMiniBarPresentation,
    onExpand: () -> Unit,
    onOpen: (RavenRoute.AudioWork) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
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
    Box(
        modifier = modifier.padding(start = AUDIO_MINI_BAR_ORB_EDGE_INSET, bottom = AUDIO_MINI_BAR_ORB_EDGE_INSET),
    ) {
        Box(
            modifier = Modifier
                .size(AUDIO_MINI_BAR_ORB_SIZE)
                .ravenSpringPress(interactionSource = interactionSource)
                .shadow(
                    elevation = AUDIO_MINI_BAR_ORB_SHADOW,
                    shape = CircleShape,
                    ambientColor = colors.crimson.copy(alpha = 0.22f),
                    spotColor = colors.crimson.copy(alpha = 0.30f),
                )
                .clip(CircleShape)
                .semantics { contentDescription = AUDIO_MINI_BAR_ORB_DESCRIPTION }
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onLongClickLabel = "打开音声作品详情",
                    onLongClick = {
                        feedback.perform(RavenFeedbackEffect.LONG_PRESS)
                        onOpen(route)
                    },
                    onClick = {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onExpand()
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            AudioMiniBarOrbBackdrop(presentation = presentation, interactionSource = interactionSource)
            AudioMiniBarOrbProgressRing(progress = presentation.progress, isPlaying = presentation.isPlaying)
            AudioMiniBarOrbGlyph(
                isPlaying = presentation.isPlaying,
                isBuffering = presentation.isBuffering,
            )
        }
    }
}

@Composable
private fun AudioMiniBarOrbBackdrop(
    presentation: AudioMiniBarPresentation,
    interactionSource: MutableInteractionSource,
) {
    val colors = LocalRavenColors.current
    if (presentation.coverUrl.isNotBlank()) {
        Box(modifier = Modifier.fillMaxSize()) {
            RavenImage(
                url = presentation.coverUrl,
                siteId = presentation.siteId,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                showErrorIcon = false,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.canvas.copy(alpha = 0.44f))
                    .ravenInteractiveLight(interactionSource = interactionSource, shape = CircleShape),
            )
        }
    } else {
        RavenGlassSurface(
            modifier = Modifier
                .fillMaxSize()
                .ravenInteractiveLight(interactionSource = interactionSource, shape = CircleShape),
            variant = RavenGlassVariant.Clear,
            tier = RavenMaterialTier.THIN,
            shape = CircleShape,
            borderColor = colors.hairline,
            borderWidth = 0.75.dp,
        ) {}
    }
}

@Composable
private fun AudioMiniBarOrbProgressRing(progress: Float, isPlaying: Boolean) {
    val colors = LocalRavenColors.current
    val trackColor = colors.rimHighlight
    val activeColor = if (isPlaying) colors.crimson else colors.crimson.copy(alpha = 0.65f)
    Canvas(modifier = Modifier.fillMaxSize()) {
        val strokePx = AUDIO_MINI_BAR_RING_STROKE.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(size.width - strokePx, size.height - strokePx)
        val topLeft = Offset(inset, inset)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx),
        )
        if (progress > 0f) {
            drawArc(
                color = activeColor,
                startAngle = -90f,
                sweepAngle = 360f * progress,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun AudioMiniBarOrbGlyph(isPlaying: Boolean, isBuffering: Boolean) {
    val colors = LocalRavenColors.current
    if (isBuffering) {
        RavenCircularProgress(
            modifier = Modifier.size(AUDIO_MINI_BAR_ORB_BUFFER_RING_SIZE),
            color = colors.crimson,
            trackColor = colors.rimHighlight,
            strokeWidth = 2.dp,
            size = AUDIO_MINI_BAR_ORB_BUFFER_RING_SIZE,
        )
    }
    RavenMorphIcon(
        glyph = if (isPlaying) RavenMorphIcons.VolumeOn else RavenMorphIcons.Play,
        tint = if (isPlaying) colors.inkPrimary else colors.crimson,
        size = AUDIO_MINI_BAR_ORB_GLYPH_SIZE,
        strokeWidth = 2.dp,
    )
}
