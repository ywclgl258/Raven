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
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.rememberRavenMotionBoost
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.player.AudioQuickControlSheet
import org.koin.compose.koinInject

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
    modifier: Modifier = Modifier,
    applyNavigationBarsPadding: Boolean = false,
) {
    val controller = koinInject<AudioPlaybackController>()
    val privateLibrary = koinInject<PrivateLibraryAccess>()
    val siteRegistry = koinInject<SiteRegistry>()
    val playback = controller.state.collectAsStateWithLifecycle()
    val visibility = remember(privateLibrary) { privateLibrary.observe() }
        .collectAsStateWithLifecycle(initialValue = privateLibrary.snapshot())
    val motionReduced = LocalMotionReduced.current
    val presentation by remember(playback, visibility, siteRegistry) {
        derivedStateOf(structuralEqualityPolicy()) {
            val policy = visibility.value
            playback.value?.takeIf { policy?.allowsMedia(it.siteId, it.mediaId) == true }
                ?.let { state ->
                    state.toMiniBarPresentation(
                        siteName = siteRegistry.get(state.siteId)?.descriptor?.displayName.orEmpty(),
                    )
                }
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

    AnimatedVisibility(
        visible = isShown,
        modifier = modifier.ravenMotionFrameRate(active = transitionBoost),
        enter = audioMiniBarEnterTransition(motionReduced),
        exit = audioMiniBarExitTransition(motionReduced),
    ) {
        if (renderPresentation != null) {
            AudioMiniBarCapsule(
                presentation = renderPresentation,
                playback = playback,
                applyNavigationBarsPadding = applyNavigationBarsPadding,
                onExpand = { quickControlsShown = true },
                onOpen = onOpen,
                onTogglePlayPause = controller::togglePlayPause,
                onStop = controller::stop,
            )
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
