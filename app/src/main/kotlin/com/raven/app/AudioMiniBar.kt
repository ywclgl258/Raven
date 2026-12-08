package com.raven.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.model.RavenRoute
import com.raven.app.feature.player.AudioQuickControlSheet
import org.koin.compose.koinInject

private const val AUDIO_MINI_BAR_MOTION_BOOST_MS = 420L
private const val AUDIO_MINI_BAR_ORB_ENTER_SCALE = 0.45f
private const val AUDIO_MINI_BAR_ORB_EXIT_SCALE = 0.45f

/**
 * 音声后台播放的左下角悬浮播放球：离开音声页后浮驻内容区左下角，
 * 点击展开玻璃快速控制面板，长按进入完整作品详情页。
 */
@Composable
fun AudioMiniBar(
    visible: Boolean,
    onOpen: (RavenRoute.AudioWork) -> Unit,
    modifier: Modifier = Modifier,
    applyNavigationBarsPadding: Boolean = false,
) {
    val controller = koinInject<AudioPlaybackController>()
    val privateLibrary = koinInject<PrivateLibraryAccess>()
    val playback = controller.state.collectAsStateWithLifecycle()
    val visibility = remember(privateLibrary) { privateLibrary.observe() }
        .collectAsStateWithLifecycle(initialValue = privateLibrary.snapshot())
    val motionReduced = LocalMotionReduced.current
    val presentation by remember(playback, visibility) {
        derivedStateOf(structuralEqualityPolicy()) {
            val policy = visibility.value
            playback.value?.takeIf { policy?.allowsMedia(it.siteId, it.mediaId) == true }
                ?.toMiniBarPresentation()
        }
    }
    val playbackStopped by remember(playback) {
        derivedStateOf(structuralEqualityPolicy()) { playback.value == null }
    }
    var lastVisiblePresentation by remember { mutableStateOf<AudioMiniBarPresentation?>(null) }
    // Keep the exit animation after stopping, while still applying the current visibility policy.
    val exitPresentation = if (presentation == null && playbackStopped) {
        lastVisiblePresentation?.takeIf { visibility.value?.allowsMedia(it.siteId, it.mediaId) == true }
    } else {
        null
    }
    val renderPresentation = presentation ?: exitPresentation
    SideEffect { lastVisiblePresentation = renderPresentation }
    val isShown = visible && presentation != null
    val transitionBoost = rememberRavenMotionBoost(
        trigger = isShown,
        durationMillis = AUDIO_MINI_BAR_MOTION_BOOST_MS,
    )
    var quickControlsShown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(isShown) {
        if (!isShown) quickControlsShown = false
    }

    // Bottom-start anchoring keeps the orb clear of the bottom-end scroll-to-top button.
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (applyNavigationBarsPadding) Modifier.navigationBarsPadding() else Modifier),
        contentAlignment = Alignment.BottomStart,
    ) {
        AnimatedVisibility(
            visible = isShown,
            modifier = Modifier.ravenMotionFrameRate(active = transitionBoost),
            enter = audioMiniBarEnterTransition(motionReduced),
            exit = audioMiniBarExitTransition(motionReduced),
        ) {
            if (renderPresentation != null) {
                AudioMiniBarOrb(
                    presentation = renderPresentation,
                    onExpand = { quickControlsShown = true },
                    onOpen = onOpen,
                )
            }
        }
    }

    if (isShown && quickControlsShown) {
        AudioQuickControlSheet(
            onDismiss = { quickControlsShown = false },
            onOpenDetail = { route ->
                quickControlsShown = false
                onOpen(route)
            },
        )
    }
}

private fun audioMiniBarEnterTransition(motionReduced: Boolean): EnterTransition =
    if (motionReduced) {
        EnterTransition.None
    } else {
        scaleIn(
            initialScale = AUDIO_MINI_BAR_ORB_ENTER_SCALE,
            animationSpec = RavenMotion.interactiveSpringSpec<Float>(),
        ) + slideInVertically(
            animationSpec = RavenMotion.interactiveSpringSpec<IntOffset>(),
            initialOffsetY = { (it * 0.55f).toInt() },
        ) + fadeIn(
            animationSpec = RavenMotion.interactiveSpringSpec<Float>(),
        )
    }

private fun audioMiniBarExitTransition(motionReduced: Boolean): ExitTransition =
    if (motionReduced) {
        ExitTransition.None
    } else {
        scaleOut(
            targetScale = AUDIO_MINI_BAR_ORB_EXIT_SCALE,
            animationSpec = RavenMotion.responsiveSpringSpec<Float>(),
        ) + slideOutVertically(
            animationSpec = RavenMotion.responsiveSpringSpec<IntOffset>(),
            targetOffsetY = { (it * 0.35f).toInt() },
        ) + fadeOut(
            animationSpec = RavenMotion.responsiveSpringSpec<Float>(),
        )
    }
