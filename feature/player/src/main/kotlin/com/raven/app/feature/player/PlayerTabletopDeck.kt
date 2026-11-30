package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Hd
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.TimeBookmark
import kotlinx.coroutines.flow.StateFlow

/**
 * Lower-half interactive deck rendered when a foldable device enters horizontal Tabletop posture
 * (`currentWindowAdaptiveInfo().windowPosture.isTabletop`). Video stays unobstructed in the upper
 * half while scrubber, transport, skip-intro, queue, and bookmarks sit comfortably below the hinge.
 */
@Composable
internal fun PlayerTabletopControlDeck(
    uiState: PlayerUiState,
    progressStateFlow: StateFlow<PlayerProgressSnapshot>,
    onTogglePlayPause: () -> Unit,
    onSeekByStep: (Boolean) -> Unit,
    onScrubStart: () -> Unit,
    onScrubPositionChange: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onOpenSettingsSheet: () -> Unit,
    onOpenQueueSheet: () -> Unit,
    onOpenAddBookmark: () -> Unit,
    onJumpBookmark: (TimeBookmark) -> Unit,
    onExecuteSkipPrompt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val liveProgress by progressStateFlow.collectAsStateWithLifecycle()
    val durationMs = maxOf(uiState.effectiveDurationMs, liveProgress.durationMs)
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosMs by remember { mutableLongStateOf(0L) }
    val displayedPosMs = if (isScrubbing) scrubPosMs else liveProgress.positionMs

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = uiState.title.ifBlank { "视频播放" },
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${RavenFormatters.formatDurationMs(displayedPosMs)} / " +
                    if (durationMs > 0L) RavenFormatters.formatDurationMs(durationMs) else "--:--",
                style = RavenTabularTextStyle.copy(fontWeight = FontWeight.Medium),
                color = colors.inkSecondary,
            )
        }

        PlayerAbScrubber(
            positionMs = displayedPosMs,
            bufferedPositionMs = liveProgress.bufferedPositionMs,
            durationMs = durationMs,
            loopRange = uiState.loopRange,
            isScrubbing = isScrubbing,
            onScrubStart = { targetMs ->
                isScrubbing = true
                scrubPosMs = targetMs
                onScrubStart()
                onScrubPositionChange(targetMs)
            },
            onScrubMove = { targetMs ->
                scrubPosMs = targetMs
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
            timeBookmarks = uiState.timeBookmarks,
            skipRule = uiState.activeSkipRule,
            modifier = Modifier.fillMaxWidth(),
        )

        // Centered tactile transport controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            IconButton(onClick = { onSeekByStep(false) }) {
                Icon(
                    imageVector = Icons.Rounded.FastRewind,
                    contentDescription = "快退",
                    tint = colors.inkPrimary,
                    modifier = Modifier.size(28.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.crimson)
                    .ravenSpringPress()
                    .clickable(role = Role.Button, onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center,
            ) {
                RavenMorphIcon(
                    glyph = when {
                        uiState.isEnded -> RavenMorphIcons.Replay
                        uiState.isPlaying -> RavenMorphIcons.Pause
                        else -> RavenMorphIcons.Play
                    },
                    contentDescription = if (uiState.isPlaying && !uiState.isEnded) "暂停" else "播放",
                    tint = colors.inkPrimary,
                    size = 26.dp,
                    springPreset = MorphSpringPreset.SNAPPY,
                )
            }
            IconButton(onClick = { onSeekByStep(true) }) {
                Icon(
                    imageVector = Icons.Rounded.FastForward,
                    contentDescription = "快进",
                    tint = colors.inkPrimary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        // Quick action pills
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp),
        ) {
            uiState.activeSkipPrompt?.let { prompt ->
                item(key = "tabletop_skip") {
                    TabletopActionChip(
                        icon = Icons.Rounded.SkipNext,
                        label = prompt.label,
                        highlighted = true,
                        onClick = onExecuteSkipPrompt,
                    )
                }
            }
            item(key = "tabletop_speed") {
                TabletopActionChip(
                    icon = Icons.Rounded.Speed,
                    label = uiState.activeSpeedLabel,
                    highlighted = uiState.effectivePlaybackSpeed != 1.0f || uiState.isTemporarySpeedLocked,
                    onClick = onOpenSpeedSheet,
                )
            }
            if (uiState.canChooseQuality) {
                item(key = "tabletop_quality") {
                    TabletopActionChip(
                        icon = Icons.Rounded.Hd,
                        label = uiState.activeQualityLabel,
                        onClick = onOpenQualitySheet,
                    )
                }
            }
            uiState.queue?.let { queue ->
                item(key = "tabletop_queue") {
                    TabletopActionChip(
                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                        label = "队列 ${queue.currentIndex + 1}/${queue.totalCount}",
                        highlighted = true,
                        onClick = onOpenQueueSheet,
                    )
                }
            }
            item(key = "tabletop_bookmark") {
                TabletopActionChip(
                    icon = Icons.Rounded.BookmarkAdd,
                    label = "添加书签",
                    onClick = onOpenAddBookmark,
                )
            }
            item(key = "tabletop_settings") {
                TabletopActionChip(
                    icon = Icons.Rounded.Tune,
                    label = "更多设置",
                    onClick = onOpenSettingsSheet,
                )
            }
        }

        if (uiState.timeBookmarks.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(items = uiState.timeBookmarks, key = { it.id }) { bm ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clip(RavenShapes.ControlShape)
                            .background(colors.surface1)
                            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                            .clickable(role = Role.Button) { onJumpBookmark(bm) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = RavenFormatters.formatDurationMs(bm.positionMs),
                            style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.crimson,
                        )
                        Text(
                            text = bm.label.ifBlank { "时间书签" },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}

@Composable
private fun TabletopActionChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    highlighted: Boolean = false,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(RavenShapes.PillShape)
            .background(if (highlighted) colors.crimson.copy(alpha = 0.16f) else colors.surface1)
            .border(
                width = 0.5.dp,
                color = if (highlighted) colors.crimson.copy(alpha = 0.45f) else colors.hairline,
                shape = RavenShapes.PillShape,
            )
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlighted) colors.crimson else colors.inkPrimary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (highlighted) colors.crimson else colors.inkPrimary,
            maxLines = 1,
        )
    }
}
