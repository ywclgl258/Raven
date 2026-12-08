package com.raven.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.RavenRoute

internal val AUDIO_MINI_BAR_ORB_SIZE = 56.dp
private val AUDIO_MINI_BAR_ORB_SHADOW = 12.dp
private val AUDIO_MINI_BAR_ORB_GLYPH_SIZE = 22.dp
private val AUDIO_MINI_BAR_ORB_BUFFER_RING_SIZE = 40.dp
private val AUDIO_MINI_BAR_ORB_EDGE_INSET = 18.dp

/** 无障碍朗读文案：明确说明该悬浮球会打开音声播放控制。 */
internal const val AUDIO_MINI_BAR_ORB_DESCRIPTION = "打开音声播放控制"

/**
 * 左下角悬浮音声播放球：点击展开玻璃快速控制面板，长按进入完整作品详情页。
 * 按钮态只保留播放/暂停语义，缓冲时叠加静态细环提示。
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
        RavenFrostedBox(
            modifier = Modifier
                .size(AUDIO_MINI_BAR_ORB_SIZE)
                .ravenSpringPress(interactionSource = interactionSource)
                .shadow(
                    elevation = AUDIO_MINI_BAR_ORB_SHADOW,
                    shape = CircleShape,
                    ambientColor = colors.crimson.copy(alpha = 0.22f),
                    spotColor = colors.crimson.copy(alpha = 0.30f),
                )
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
            shape = CircleShape,
            borderColor = if (presentation.isPlaying) {
                colors.crimson.copy(alpha = 0.55f)
            } else {
                colors.hairline
            },
            borderWidth = 1.dp,
            tier = RavenMaterialTier.THIN,
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .ravenInteractiveLight(interactionSource = interactionSource, shape = CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                AudioMiniBarOrbGlyph(
                    isPlaying = presentation.isPlaying,
                    isBuffering = presentation.isBuffering,
                )
            }
        }
    }
}

/** 播放/暂停字形；缓冲时叠加静态细环，避免常驻动画帧开销。 */
@Composable
private fun AudioMiniBarOrbGlyph(isPlaying: Boolean, isBuffering: Boolean) {
    val colors = LocalRavenColors.current
    if (isBuffering) {
        Box(
            modifier = Modifier
                .size(AUDIO_MINI_BAR_ORB_BUFFER_RING_SIZE)
                .border(
                    width = 2.dp,
                    color = colors.crimson.copy(alpha = 0.30f),
                    shape = CircleShape,
                ),
        )
    }
    RavenMorphIcon(
        glyph = if (isPlaying) RavenMorphIcons.Pause else RavenMorphIcons.Play,
        tint = if (isBuffering) colors.crimson.copy(alpha = 0.55f) else colors.crimson,
        size = AUDIO_MINI_BAR_ORB_GLYPH_SIZE,
        strokeWidth = 2.dp,
    )
}
