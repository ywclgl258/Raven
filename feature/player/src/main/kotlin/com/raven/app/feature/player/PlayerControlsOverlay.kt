package com.raven.app.feature.player

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.component.RavenBloubLoadingIndicator
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.ravenSquashPress
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow

/**
 * Full player overlay stack: frosted top/bottom control chrome, A-B marked scrubber, lock mode
 * unlock pill, long-press temporary speed pill, notice toast, buffering indicator, playback error
 * card, and end-of-video sequential queue confirmation card.
 */
@Composable
internal fun PlayerControlsOverlay(
    uiState: PlayerUiState,
    controlsVisible: Boolean,
    unlockPillVisible: Boolean,
    scrubbingPreviewFrame: Bitmap?,
    onBackClick: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubPositionChange: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleLock: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onRetry: () -> Unit,
    onOpenSiteAccount: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onConfirmQueueNext: () -> Unit,
    onEndQueue: () -> Unit,
    onOpenQueue: () -> Unit,
    onCancelAutoContinue: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
    progressStateFlow: StateFlow<PlayerProgressSnapshot>? = null,
    onScrubCancel: () -> Unit = {},
    onOpenAbLoopSheet: () -> Unit = {},
    onUnlockTempSpeed: () -> Unit = {},
    onExecuteSkipPrompt: () -> Unit = {},
    onDismissSkipPrompt: () -> Unit = {},
    onStopCast: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val supportsPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    val activeError = (uiState.loadError ?: uiState.playbackError).takeUnless { uiState.isRefreshingExpiredStream }
    Box(modifier = modifier.fillMaxSize()) {
        // 1. Lock mode: hide all controls, expose only subtle left "解锁画面" pill
        if (uiState.isLocked) {
            AnimatedVisibility(
                visible = unlockPillVisible,
                enter = if (motionReduced) EnterTransition.None else fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)),
                exit = if (motionReduced) ExitTransition.None else fadeOut(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .then(if (uiState.isFullscreen) Modifier.displayCutoutPadding() else Modifier)
                    .padding(start = 16.dp),
            ) {
                RavenFrostedBox(
                    shape = RavenShapes.PillShape,
                    reduceTransparency = reduceTransparency,
                    borderColor = colors.rimHighlight,
                    modifier = Modifier
                        .ravenSquashPress()
                        .clickable(role = Role.Button, onClick = onToggleLock)
                        .testTag(PlayerTestTags.PLAYER_UNLOCK_PILL),
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RavenMorphIcon(
                            glyph = if (uiState.isLocked) RavenMorphIcons.LockClosed else RavenMorphIcons.LockOpen,
                            contentDescription = "解锁画面",
                            tint = colors.crimson,
                            size = 18.dp,
                            springPreset = MorphSpringPreset.SNAPPY,
                        )
                        Text(
                            text = "解锁画面",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.inkPrimary,
                        )
                    }
                }
            }
            // 锁屏时失败只表现为静止画面，给一个能解锁查看的最简提示。
            if (activeError != null) {
                RavenFrostedBox(
                    shape = RavenShapes.PillShape,
                    reduceTransparency = reduceTransparency,
                    borderColor = colors.rimHighlight,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 28.dp),
                ) {
                    Text(
                        text = "播放出错 · 解锁查看",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            return@Box
        }

        val waitingLabel = when {
            uiState.isRefreshingExpiredStream -> "正在刷新播放地址…"
            activeError != null -> null
            uiState.isLoadingDetail -> "正在加载视频…"
            // 暂停/未意图播放时的 BUFFERING 不等于还在缓冲，继续显示会遮住播放键并让用户以为卡死。
            uiState.isBuffering && uiState.playWhenReady -> "正在缓冲…"
            // P1-V2: 仅在意图播放且尚未首帧/恢复期展示「正在恢复画面…」，关闭自动播放时始终露出中央播放键。
            uiState.isInitialized && uiState.playWhenReady && !uiState.isVideoFrameReady &&
                (uiState.isPlaying || uiState.videoRecoveryGeneration > 0L) -> "正在恢复画面…"
            else -> null
        }

        val showChrome = controlsVisible && !uiState.showQueueNextOverlay

        // 2a. Top frosted header bar (slides cleanly from top edge)
        AnimatedVisibility(
            visible = showChrome,
            enter = if (motionReduced) {
                EnterTransition.None
            } else {
                fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)) +
                    slideInVertically(tween(200, easing = RavenMotion.HarmonyDecelerationEasing)) { -it }
            },
            exit = if (motionReduced) {
                ExitTransition.None
            } else {
                fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)) +
                    slideOutVertically(tween(170, easing = RavenMotion.HarmonyDecelerationEasing)) { -it }
            },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            PlayerTopBar(
                uiState = uiState,
                supportsPip = supportsPip,
                onBackClick = onBackClick,
                onOpenQueue = onOpenQueue,
                onOpenSleepTimerSheet = onOpenSleepTimerSheet,
                onToggleLock = onToggleLock,
                onRequestPip = onRequestPip,
                onOpenSettingsSheet = onOpenSettingsSheet,
            )
        }

        // 2b. Center Play / Pause / Replay medallion
        AnimatedVisibility(
            visible = showChrome && waitingLabel == null && activeError == null,
            enter = if (motionReduced) {
                EnterTransition.None
            } else {
                fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) +
                    scaleIn(initialScale = 0.88f, animationSpec = tween(180, easing = RavenMotion.HarmonyDecelerationEasing))
            },
            exit = if (motionReduced) {
                ExitTransition.None
            } else {
                fadeOut(tween(130, easing = RavenMotion.HarmonyDecelerationEasing)) +
                    scaleOut(targetScale = 0.88f, animationSpec = tween(150, easing = RavenMotion.HarmonyDecelerationEasing))
            },
            modifier = Modifier.align(Alignment.Center),
        ) {
            RavenFrostedBox(
                shape = CircleShape,
                reduceTransparency = reduceTransparency,
                borderColor = colors.rimHighlight,
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(58.dp)
                    .ravenSquashPress()
                    .clickable(role = Role.Button, onClick = onTogglePlayPause),
            ) {
                RavenMorphIcon(
                    glyph = when {
                        uiState.isEnded -> RavenMorphIcons.Replay
                        uiState.isPlaying -> RavenMorphIcons.Pause
                        else -> RavenMorphIcons.Play
                    },
                    contentDescription = if (uiState.isPlaying && !uiState.isEnded) "暂停" else "播放",
                    tint = colors.inkPrimary,
                    size = 30.dp,
                    strokeWidth = 2.2.dp,
                    springPreset = MorphSpringPreset.SNAPPY,
                )
            }
        }

        // 2c. Bottom scrim + scrubber (slides cleanly from bottom edge; collects high-freq progress ONLY when visible!)
        AnimatedVisibility(
            visible = showChrome,
            enter = if (motionReduced) {
                EnterTransition.None
            } else {
                fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)) +
                    slideInVertically(tween(200, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
            },
            exit = if (motionReduced) {
                ExitTransition.None
            } else {
                fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)) +
                    slideOutVertically(tween(170, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val liveProgress = if (progressStateFlow != null) {
                progressStateFlow.collectAsStateWithLifecycle().value
            } else {
                null
            }
            val barState = if (liveProgress != null) {
                uiState.copy(
                    positionMs = liveProgress.positionMs,
                    bufferedPositionMs = liveProgress.bufferedPositionMs,
                    durationMs = maxOf(uiState.durationMs, liveProgress.durationMs),
                )
            } else {
                uiState
            }
            PlayerBottomBar(
                uiState = barState,
                previewFrame = scrubbingPreviewFrame,
                onTogglePlayPause = onTogglePlayPause,
                onScrubStart = onScrubStart,
                onScrubPositionChange = onScrubPositionChange,
                onScrubCommit = onScrubCommit,
                onScrubCancel = onScrubCancel,
                onOpenAbLoopSheet = onOpenAbLoopSheet,
                onOpenSpeedSheet = onOpenSpeedSheet,
                onOpenQualitySheet = onOpenQualitySheet,
                onToggleFullscreen = onToggleFullscreen,
            )
        }

        // 3. Long-press temporary playback speed pill (supports upward-lock & click-to-cancel)
        AnimatedVisibility(
            visible = uiState.isTemporarySpeedActive,
            enter = if (motionReduced) {
                EnterTransition.None
            } else {
                fadeIn(tween(120, easing = RavenMotion.HarmonyDecelerationEasing)) +
                    scaleIn(initialScale = 0.92f, animationSpec = tween(150))
            },
            exit = if (motionReduced) {
                ExitTransition.None
            } else {
                fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing))
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(if (uiState.isFullscreen) Modifier.statusBarsPadding() else Modifier)
                .padding(top = if (showChrome) 64.dp else 14.dp, start = 16.dp, end = 16.dp),
        ) {
            val isLockedSpeed = uiState.isTemporarySpeedLocked
            RavenFrostedBox(
                shape = RavenShapes.PillShape,
                reduceTransparency = reduceTransparency,
                borderColor = if (isLockedSpeed) colors.crimson.copy(alpha = 0.65f) else colors.rimHighlight,
                modifier = Modifier
                    .then(
                        if (isLockedSpeed) {
                            Modifier.clickable(role = Role.Button, onClick = onUnlockTempSpeed)
                        } else {
                            Modifier
                        },
                    )
                    .testTag(PlayerTestTags.PLAYER_TEMP_SPEED_PILL),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (isLockedSpeed) Icons.Rounded.Lock else Icons.Rounded.FastForward,
                        contentDescription = null,
                        tint = colors.crimson,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (isLockedSpeed) {
                            "${formatSpeedLabel(uiState.temporarySpeedValue)} 已锁定 · 点按取消"
                        } else {
                            "${formatSpeedLabel(uiState.temporarySpeedValue)} · 上滑锁定 · 左右调档"
                        },
                        style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 4. Transient notice banner (dynamically clears top bar + statusBar insets)
        AnimatedVisibility(
            visible = !uiState.noticeMessage.isNullOrBlank() && !uiState.isTemporarySpeedActive,
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(if (uiState.isFullscreen) Modifier.statusBarsPadding() else Modifier)
                .padding(top = if (showChrome) 64.dp else 14.dp, start = 20.dp, end = 20.dp),
        ) {
            val notice = uiState.noticeMessage.orEmpty()
            RavenFrostedBox(
                shape = RavenShapes.PillShape,
                reduceTransparency = reduceTransparency,
                borderColor = colors.hairline,
                modifier = Modifier
                    .clickable(onClick = onDismissNotice)
                    .testTag(PlayerTestTags.PLAYER_NOTICE_BANNER),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 4b. Active LAN Cast viewport status pill (P2-V3)
        val castDevice = uiState.activeCastDevice
        AnimatedVisibility(
            visible = castDevice != null && activeError == null,
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(130, easing = RavenMotion.HarmonyDecelerationEasing)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .then(if (uiState.isFullscreen) Modifier.statusBarsPadding() else Modifier)
                .padding(top = if (showChrome) 66.dp else 18.dp, start = 20.dp, end = 20.dp),
        ) {
            if (castDevice != null) {
                RavenFrostedBox(
                    shape = RavenShapes.PillShape,
                    reduceTransparency = reduceTransparency,
                    borderColor = colors.crimson.copy(alpha = 0.55f),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CastConnected,
                            contentDescription = null,
                            tint = colors.crimson,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "正在投屏至 ${castDevice.friendlyName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = "断开",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.crimson,
                            modifier = Modifier
                                .clip(RavenShapes.PillShape)
                                .clickable(role = Role.Button, onClick = onStopCast)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        // 4c. Local offline Intro / Outro Skip Prompt pill (bottom-end frosted capsule, Phase 4)
        val skipPrompt = uiState.activeSkipPrompt
        AnimatedVisibility(
            visible = skipPrompt != null && activeError == null && !uiState.showQueueNextOverlay,
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .then(if (uiState.isFullscreen) Modifier.displayCutoutPadding().navigationBarsPadding() else Modifier)
                .padding(end = 14.dp, bottom = if (showChrome) 96.dp else 18.dp),
        ) {
            if (skipPrompt != null) {
                RavenFrostedBox(
                    shape = RavenShapes.PillShape,
                    reduceTransparency = reduceTransparency,
                    borderColor = colors.rimHighlight,
                    modifier = Modifier.testTag(PlayerTestTags.PLAYER_SKIP_PROMPT_PILL),
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .padding(start = 14.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .clickable(role = Role.Button, onClick = onExecuteSkipPrompt)
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = null,
                                tint = colors.crimson,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = skipPrompt.label,
                                style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.inkPrimary,
                            )
                        }
                        IconButton(
                            onClick = onDismissSkipPrompt,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "忽略跳过提示",
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        // 5. Buffering or loading spinner
        AnimatedVisibility(
            visible = waitingLabel != null,
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenBloubLoadingIndicator(
                    size = 36.dp,
                    accentColor = colors.crimson,
                )
                waitingLabel?.let { label ->
                    Text(text = label, style = MaterialTheme.typography.labelMedium, color = colors.inkPrimary)
                }
            }
        }

        // 6. Error overlay inside video viewport
        AnimatedVisibility(
            visible = activeError != null,
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            if (activeError != null) {
                PlayerSurfaceErrorOverlay(
                    message = activeError,
                    requiresAuth = uiState.requiresAuth,
                    hasExternalPlayers = uiState.externalPlayers.isNotEmpty() || uiState.url.startsWith("http"),
                    onRetry = onRetry,
                    onOpenSiteAccount = onOpenSiteAccount,
                    onOpenExternalPlayers = onOpenExternalPlayers,
                )
            }
        }

        // 7. End-of-video Sequential Queue Next confirmation overlay
        val queue = uiState.queue
        AnimatedVisibility(
            visible = uiState.showQueueNextOverlay && queue?.nextItem != null,
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)) + scaleIn(initialScale = 0.95f),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            if (queue?.nextItem != null) {
                PlayerQueueEndedOverlay(
                    queue = queue,
                    onConfirmNext = onConfirmQueueNext,
                    onEndQueue = onEndQueue,
                    onOpenQueue = onOpenQueue,
                    onCancelAutoContinue = onCancelAutoContinue,
                )
            }
        }
    }
}

@Composable
private fun PlayerTopBar(
    uiState: PlayerUiState,
    supportsPip: Boolean,
    onBackClick: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onToggleLock: () -> Unit,
    onRequestPip: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.canvas.copy(alpha = 0.84f),
                        colors.canvas.copy(alpha = 0.36f),
                        Color.Transparent,
                    ),
                ),
            )
            .then(
                if (uiState.isFullscreen) {
                    Modifier
                        .displayCutoutPadding()
                        .statusBarsPadding()
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(
            onClick = onBackClick,
            modifier = Modifier.ravenSquashPress(),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "返回",
                tint = colors.inkPrimary,
            )
        }

        // P1-V6: Removed redundant top-bar quality pill (kept in bottom bar) so title gets full room.
        Text(
            text = uiState.title.ifBlank { "视频播放" },
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        // P1-V6: Surface direct Queue/Episodes entry in top bar whenever a playback queue is active.
        uiState.queue?.let { queue ->
            PlayerMiniControlPill(
                text = "队列 ${queue.currentIndex + 1}/${queue.totalCount}",
                highlighted = true,
                leadingIcon = Icons.AutoMirrored.Rounded.QueueMusic,
                onClick = onOpenQueue,
                modifier = Modifier.testTag(PlayerTestTags.PLAYER_QUEUE_PILL),
            )
        }

        if (uiState.sleepTimer.isActive) {
            PlayerMiniControlPill(
                text = uiState.sleepTimer.formattedRemaining,
                highlighted = true,
                leadingIcon = Icons.Rounded.Bedtime,
                onClick = onOpenSleepTimerSheet,
                modifier = Modifier.testTag(PlayerTestTags.PLAYER_SLEEP_INDICATOR),
            )
        }

        IconButton(
            onClick = onToggleLock,
            modifier = Modifier
                .ravenSquashPress()
                .testTag(PlayerTestTags.PLAYER_LOCK_BUTTON),
        ) {
            RavenMorphIcon(
                glyph = if (uiState.isLocked) RavenMorphIcons.LockClosed else RavenMorphIcons.LockOpen,
                contentDescription = "锁屏",
                tint = colors.inkPrimary,
                size = 20.dp,
                springPreset = MorphSpringPreset.SNAPPY,
            )
        }

        if (supportsPip) {
            IconButton(
                onClick = onRequestPip,
                modifier = Modifier
                    .ravenSquashPress()
                    .testTag(PlayerTestTags.PLAYER_PIP_BUTTON),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PictureInPictureAlt,
                    contentDescription = "画中画",
                    tint = colors.inkPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        IconButton(
            onClick = onOpenSettingsSheet,
            modifier = Modifier
                .ravenSquashPress()
                .testTag(PlayerTestTags.PLAYER_MORE_BUTTON),
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = "播放设置",
                tint = colors.inkPrimary,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

@Composable
private fun PlayerBottomBar(
    uiState: PlayerUiState,
    previewFrame: Bitmap?,
    onTogglePlayPause: () -> Unit,
    onScrubStart: () -> Unit,
    onScrubPositionChange: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    onOpenAbLoopSheet: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val durationMs = uiState.effectiveDurationMs
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }

    val displayedPositionMs = if (isScrubbing) scrubPositionMs else uiState.positionMs
    val snappedBookmark = if (isScrubbing) {
        snapToNearestBookmark(scrubPositionMs, durationMs, uiState.timeBookmarks)
    } else {
        null
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        colors.canvas.copy(alpha = 0.45f),
                        colors.canvas.copy(alpha = 0.88f),
                    ),
                ),
            )
            .then(
                if (uiState.isFullscreen) {
                    Modifier
                        .displayCutoutPadding()
                        .navigationBarsPadding()
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        AnimatedVisibility(
            visible = isScrubbing,
            enter = if (motionReduced) EnterTransition.None else fadeIn(tween(120, easing = RavenMotion.HarmonyDecelerationEasing)),
            exit = if (motionReduced) ExitTransition.None else fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                val baseTimestamp = RavenFormatters.formatDurationMs(scrubPositionMs)
                val bookmarkNote = snappedBookmark?.label?.trim()?.takeIf { it.isNotEmpty() }
                val caption = if (bookmarkNote != null) "$baseTimestamp · $bookmarkNote" else baseTimestamp
                val frame = previewFrame
                if (frame == null) {
                    SeekPreviewTimestampCapsule(caption)
                } else {
                    SeekPreviewThumbnailCard(bitmap = frame, timestampLabel = caption)
                }
            }
        }

        PlayerAbScrubber(
            positionMs = displayedPositionMs,
            bufferedPositionMs = uiState.bufferedPositionMs,
            durationMs = durationMs,
            loopRange = uiState.loopRange,
            isScrubbing = isScrubbing,
            onScrubStart = { targetMs ->
                isScrubbing = true
                scrubPositionMs = targetMs
                onScrubStart()
                onScrubPositionChange(targetMs)
            },
            onScrubMove = { targetMs ->
                scrubPositionMs = targetMs
                onScrubPositionChange(targetMs)
            },
            onScrubEnd = { targetMs ->
                isScrubbing = false
                onScrubCommit(targetMs)
            },
            onScrubCancel = {
                isScrubbing = false
                onScrubCancel()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            timeBookmarks = uiState.timeBookmarks,
            skipRule = uiState.activeSkipRule,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier
                    .ravenSquashPress()
                    .testTag(PlayerTestTags.PLAYER_PLAY_PAUSE),
            ) {
                RavenMorphIcon(
                    glyph = when {
                        uiState.isEnded -> RavenMorphIcons.Replay
                        uiState.isPlaying -> RavenMorphIcons.Pause
                        else -> RavenMorphIcons.Play
                    },
                    contentDescription = if (uiState.isPlaying && !uiState.isEnded) "暂停" else "播放",
                    tint = colors.inkPrimary,
                    size = 24.dp,
                    springPreset = MorphSpringPreset.SNAPPY,
                )
            }

            val timeText = "${RavenFormatters.formatDurationMs(displayedPositionMs)} / " +
                if (durationMs > 0L) RavenFormatters.formatDurationMs(durationMs) else "--:--"
            Text(
                text = timeText,
                style = RavenTabularTextStyle.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = colors.inkPrimary,
                maxLines = 1,
                modifier = Modifier.testTag(PlayerTestTags.PLAYER_TIME_LABEL),
            )

            if (uiState.loopRange.hasStart) {
                Spacer(modifier = Modifier.width(4.dp))
                PlayerMiniControlPill(
                    text = if (uiState.loopRange.isActive) "A-B" else "A",
                    highlighted = true,
                    onClick = onOpenAbLoopSheet,
                    enabled = true,
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            PlayerMiniControlPill(
                text = uiState.activeSpeedLabel,
                highlighted = uiState.sessionUserSpeed != null || uiState.effectivePlaybackSpeed != 1.0f || uiState.isTemporarySpeedLocked,
                onClick = onOpenSpeedSheet,
                modifier = Modifier.testTag(PlayerTestTags.PLAYER_SPEED_PILL),
            )

            Spacer(modifier = Modifier.width(4.dp))

            PlayerMiniControlPill(
                text = uiState.activeQualityLabel,
                highlighted = uiState.isOffline || uiState.isLocal,
                enabled = uiState.canChooseQuality,
                onClick = onOpenQualitySheet,
                modifier = Modifier.testTag(PlayerTestTags.PLAYER_BOTTOM_QUALITY_PILL),
            )

            IconButton(
                onClick = onToggleFullscreen,
                modifier = Modifier
                    .ravenSquashPress()
                    .testTag(PlayerTestTags.PLAYER_FULLSCREEN_BUTTON),
            ) {
                RavenMorphIcon(
                    glyph = if (uiState.isFullscreen) {
                        RavenMorphIcons.FullscreenExit
                    } else {
                        RavenMorphIcons.FullscreenEnter
                    },
                    contentDescription = if (uiState.isFullscreen) "退出全屏" else "全屏",
                    tint = colors.inkPrimary,
                    size = 24.dp,
                    springPreset = MorphSpringPreset.SNAPPY,
                )
            }
        }
    }
}

@Composable
private fun PlayerMiniControlPill(
    text: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val colors = LocalRavenColors.current
    val bg = if (highlighted) colors.crimson.copy(alpha = 0.22f) else colors.badgeBackdrop
    val border = if (highlighted) colors.crimson.copy(alpha = 0.55f) else colors.rimHighlight
    val ink = if (highlighted) colors.crimson else colors.inkPrimary

    // P1-V7: Expand outer touch box to 36dp min height while keeping the visual pill sleek.
    Box(
        modifier = modifier
            .heightIn(min = 36.dp)
            .then(
                if (enabled) {
                    Modifier
                        .ravenSpringPress()
                        .clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(RavenShapes.PillShape)
                .background(bg)
                .border(0.5.dp, border, RavenShapes.PillShape)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = text,
                style = RavenTabularTextStyle.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = ink,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PlayerSurfaceErrorOverlay(
    message: String,
    requiresAuth: Boolean,
    hasExternalPlayers: Boolean,
    onRetry: () -> Unit,
    onOpenSiteAccount: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current

    RavenFrostedBox(
        shape = RavenShapes.CardShape,
        reduceTransparency = reduceTransparency,
        borderColor = colors.rimHighlight,
        modifier = modifier.padding(horizontal = 24.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenPrimaryButton(
                    text = if (requiresAuth) "前往登录" else "重试",
                    onClick = if (requiresAuth) onOpenSiteAccount else onRetry,
                    size = RavenButtonSize.Small,
                    variant = RavenPrimaryButtonVariant.Cta,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    leadingIcon = if (requiresAuth) null else Icons.Rounded.Refresh,
                    maxLines = 2,
                )

                if (hasExternalPlayers) {
                    RavenSecondaryButton(
                        text = "站外播放",
                        onClick = onOpenExternalPlayers,
                        size = RavenButtonSize.Small,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerQueueEndedOverlay(
    queue: PlayerQueueUiState,
    onConfirmNext: () -> Unit,
    onEndQueue: () -> Unit,
    onOpenQueue: () -> Unit,
    onCancelAutoContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val nextItem = queue.nextItem ?: return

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
                text = "队列下一项 (${queue.currentIndex + 2} / ${queue.totalCount})",
                style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                color = colors.crimson,
            )
            Text(
                text = nextItem.title,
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
                    leadingIcon = Icons.Rounded.SkipNext,
                    maxLines = 2,
                )
                RavenSecondaryButton(
                    text = if (queue.autoContinueCountdownActive) "取消连播" else "结束队列",
                    onClick = if (queue.autoContinueCountdownActive) onCancelAutoContinue else onEndQueue,
                    variant = RavenSecondaryButtonVariant.Muted,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    leadingIcon = Icons.Rounded.Close,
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
