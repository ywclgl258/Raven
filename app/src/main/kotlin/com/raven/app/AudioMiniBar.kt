package com.raven.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenMorphIconButton
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.model.RavenRoute
import org.koin.compose.koinInject

/**
 * 音声后台播放的底部迷你控制栏：离开音声页后常驻内容区底槽，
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

    AnimatedVisibility(
        visible = visible && allowedSnapshot != null,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            expandVertically() + fadeIn()
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            shrinkVertically() + fadeOut()
        },
    ) {
        when (val playback = renderSnapshot) {
            null -> Unit
            else -> AudioMiniBarRow(
                playback = playback,
                applyNavigationBarsPadding = applyNavigationBarsPadding,
                onOpen = onOpen,
                onTogglePlayPause = controller::togglePlayPause,
                onStop = controller::stop,
            )
        }
    }
}

@Composable
private fun AudioMiniBarRow(
    playback: AudioPlaybackState,
    applyNavigationBarsPadding: Boolean,
    onOpen: (RavenRoute.AudioWork) -> Unit,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val route = remember(playback.siteId, playback.mediaId, playback.workUrl, playback.title, playback.coverUrl) {
        RavenRoute.AudioWork(
            siteId = playback.siteId.value,
            mediaId = playback.mediaId,
            url = playback.workUrl,
            title = playback.title,
            coverUrl = playback.coverUrl,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface1)
            .then(if (applyNavigationBarsPadding) Modifier.navigationBarsPadding() else Modifier)
            .clickable(role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onOpen(route)
            },
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenImage(
                url = playback.coverUrl,
                siteId = playback.siteId,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 52.dp, height = 38.dp)
                    .clip(MaterialTheme.shapes.small),
            )
            Spacer(modifier = Modifier.size(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playback.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = playback.currentTrackLabel
                Text(
                    text = if (sub == playback.title) "音声播放中" else "音声 · $sub",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            RavenMorphIconButton(
                glyph = if (playback.isPlaying) RavenMorphIcons.Pause else RavenMorphIcons.Play,
                contentDescription = if (playback.isPlaying) "暂停音声" else "继续播放音声",
                tint = colors.crimson,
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
        if (playback.durationMs > 0L) {
            RavenCrimsonProgressBar(
                fraction = (playback.positionMs.toFloat() / playback.durationMs.toFloat())
                    .coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth(),
                trackHeight = 2.dp,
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
}
