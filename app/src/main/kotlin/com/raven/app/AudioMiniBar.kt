package com.raven.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMorphIconButton
import com.raven.app.core.designsystem.motion.RAVEN_AMBIENT_MICRO_TARGET_FPS
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenAmbientTime
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenWindowClass
import com.raven.app.core.designsystem.theme.ambientHeroGlow
import com.raven.app.core.designsystem.theme.ravenInteractiveLight
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.rememberRavenWindowClass
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.RavenRoute
import kotlin.math.sin
import org.koin.compose.koinInject

private val AUDIO_MINI_BAR_MAX_WIDTH = 560.dp
private const val AUDIO_MINI_BAR_PRESSED_SCALE = 0.98f
private const val AUDIO_MINI_BAR_AMBIENT_GLOW_ALPHA = 0.13f
private const val AUDIO_MINI_BAR_BREATHE_SPEED = 1.4f
private const val AUDIO_MINI_BAR_MOTION_BOOST_MS = 420L

/**
 * 音声后台播放的底部光学磨砂悬浮控制胶囊：离开音声页后浮驻内容区底槽，
 * 大屏/侧边栏模式下收束至 `max = 560dp` 并居中悬浮，手机窄屏贴底圆角留白；
 * 点击打开音声详情页，右侧提供播放/暂停与关闭。
 */
@Composable
fun AudioMiniBar(
    visible: Boolean,
    onOpen: (RavenRoute.AudioWork) -> Unit,
    applyNavigationBarsPadding: Boolean = false,
) {
    val controller = koinInject<AudioPlaybackController>()
    val privateLibrary = koinInject<PrivateLibraryAccess>()
    val snapshot by controller.state.collectAsStateWithLifecycle()
    val visibility by remember(privateLibrary) { privateLibrary.observe() }
        .collectAsStateWithLifecycle(initialValue = privateLibrary.snapshot())
    val motionReduced = LocalMotionReduced.current
    val allowedSnapshot = snapshot?.takeIf { state ->
        visibility?.allowsMedia(state.siteId, state.mediaId) == true
    }
    var lastVisibleSnapshot by remember { mutableStateOf<AudioPlaybackState?>(null) }
    if (allowedSnapshot != null) {
        lastVisibleSnapshot = allowedSnapshot
    } else if (visibility != null && snapshot != null) {
        // Privacy lock just engaged; drop cached metadata immediately so exit animation cannot expose it.
        lastVisibleSnapshot = null
    }
    val renderSnapshot = allowedSnapshot ?: lastVisibleSnapshot
    val isShown = visible && allowedSnapshot != null
    val transitionBoost = rememberRavenMotionBoost(
        trigger = isShown,
        durationMillis = AUDIO_MINI_BAR_MOTION_BOOST_MS,
    )

    AnimatedVisibility(
        visible = isShown,
        modifier = Modifier.ravenMotionFrameRate(active = transitionBoost),
        enter = audioMiniBarEnterTransition(motionReduced),
        exit = audioMiniBarExitTransition(motionReduced),
    ) {
        when (val playback = renderSnapshot) {
            null -> Unit
            else -> AudioMiniBarCapsule(
                playback = playback,
                applyNavigationBarsPadding = applyNavigationBarsPadding,
                onOpen = onOpen,
                onTogglePlayPause = controller::togglePlayPause,
                onStop = controller::stop,
            )
        }
    }
}

private fun audioMiniBarEnterTransition(motionReduced: Boolean): EnterTransition =
    if (motionReduced) {
        EnterTransition.None
    } else {
        expandVertically(
            animationSpec = RavenMotion.gentleSpatialSpringSpec<IntSize>(),
            expandFrom = Alignment.Bottom,
        ) + slideInVertically(
            animationSpec = RavenMotion.interactiveSpringSpec<IntOffset>(),
            initialOffsetY = { (it * 0.35f).toInt() },
        ) + fadeIn(
            animationSpec = RavenMotion.interactiveSpringSpec<Float>(),
        )
    }

private fun audioMiniBarExitTransition(motionReduced: Boolean): ExitTransition =
    if (motionReduced) {
        ExitTransition.None
    } else {
        shrinkVertically(
            animationSpec = RavenMotion.gentleSpatialSpringSpec<IntSize>(),
            shrinkTowards = Alignment.Bottom,
        ) + slideOutVertically(
            animationSpec = RavenMotion.responsiveSpringSpec<IntOffset>(),
            targetOffsetY = { (it * 0.25f).toInt() },
        ) + fadeOut(
            animationSpec = RavenMotion.responsiveSpringSpec<Float>(),
        )
    }

@Composable
private fun AudioMiniBarCapsule(
    playback: AudioPlaybackState,
    applyNavigationBarsPadding: Boolean,
    onOpen: (RavenRoute.AudioWork) -> Unit,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val windowClass = rememberRavenWindowClass()
    val isExpandedLayout = windowClass != RavenWindowClass.COMPACT
    val containerShape = if (isExpandedLayout) RavenShapes.ButtonShape else RavenShapes.CardShape
    val capsuleInteraction = remember { MutableInteractionSource() }
    val ambientTime = rememberRavenAmbientTime(
        enabled = playback.isPlaying && !reduceTransparency,
        targetFps = RAVEN_AMBIENT_MICRO_TARGET_FPS,
    )
    val topSpecularRim = remember(colors.lightRimTop) {
        Brush.horizontalGradient(
            colors = listOf(Color.Transparent, colors.lightRimTop, Color.Transparent),
        )
    }
    val route = remember(playback.siteId, playback.mediaId, playback.workUrl, playback.title, playback.coverUrl, playback.queueToken) {
        RavenRoute.AudioWork(
            siteId = playback.siteId.value,
            mediaId = playback.mediaId,
            url = playback.workUrl,
            title = playback.title,
            coverUrl = playback.coverUrl,
            queueToken = playback.queueToken,
        )
    }
    val horizontalInset = if (isExpandedLayout) 16.dp else 10.dp
    val bottomInset = when {
        isExpandedLayout -> 10.dp
        applyNavigationBarsPadding -> 8.dp
        else -> 6.dp
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (applyNavigationBarsPadding) Modifier.navigationBarsPadding() else Modifier)
            .padding(start = horizontalInset, end = horizontalInset, top = 4.dp, bottom = bottomInset),
        contentAlignment = Alignment.Center,
    ) {
        RavenFrostedBox(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (isExpandedLayout) Modifier.widthIn(max = AUDIO_MINI_BAR_MAX_WIDTH) else Modifier)
                .ravenSpringPress(
                    interactionSource = capsuleInteraction,
                    pressedScale = AUDIO_MINI_BAR_PRESSED_SCALE,
                )
                .ravenInteractiveLight(
                    interactionSource = capsuleInteraction,
                    shape = containerShape,
                )
                .clickable(
                    interactionSource = capsuleInteraction,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = "打开正在播放的音声",
                ) {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onOpen(route)
                },
            shape = containerShape,
            reduceTransparency = reduceTransparency,
            borderColor = colors.hairline,
            tier = RavenMaterialTier.THICK,
        ) {
            if (!reduceTransparency) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            val breathe = if (playback.isPlaying && !motionReduced) {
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
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!reduceTransparency) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(topSpecularRim),
                    )
                }
                AudioMiniBarContentRow(
                    playback = playback,
                    onTogglePlayPause = onTogglePlayPause,
                    onStop = onStop,
                )
                AudioMiniBarProgressStrip(
                    positionMs = playback.positionMs,
                    durationMs = playback.durationMs,
                )
            }
        }
    }
}

@Composable
private fun AudioMiniBarContentRow(
    playback: AudioPlaybackState,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenImage(
            url = playback.coverUrl,
            siteId = playback.siteId,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(width = 48.dp, height = 40.dp)
                .clip(RavenShapes.ControlShape)
                .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = playback.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = playback.currentTrackLabel
            val statusLabel = when {
                playback.isBuffering -> "缓冲中 · $sub"
                sub == playback.title && playback.isPlaying -> "音声播放中"
                sub == playback.title -> "音声已暂停"
                else -> "音声 · $sub"
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (playback.isPlaying) colors.crimson else colors.inkTertiary),
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(4.dp))
        RavenMorphIconButton(
            glyph = if (playback.isPlaying) RavenMorphIcons.Pause else RavenMorphIcons.Play,
            contentDescription = if (playback.isPlaying) "暂停音声" else "继续播放音声",
            tint = colors.crimson,
            containerColor = colors.crimson.copy(alpha = 0.14f),
            iconSize = 18.dp,
            onClick = onTogglePlayPause,
        )
        RavenMorphIconButton(
            glyph = RavenMorphIcons.Close,
            contentDescription = "关闭音声播放",
            tint = colors.inkSecondary,
            iconSize = 16.dp,
            onClick = onStop,
        )
    }
}

@Composable
private fun AudioMiniBarProgressStrip(
    positionMs: Long,
    durationMs: Long,
) {
    val colors = LocalRavenColors.current
    if (durationMs > 0L) {
        RavenCrimsonProgressBar(
            fraction = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
            modifier = Modifier.fillMaxWidth(),
            trackHeight = 2.5.dp,
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(colors.hairline),
        )
    }
}
