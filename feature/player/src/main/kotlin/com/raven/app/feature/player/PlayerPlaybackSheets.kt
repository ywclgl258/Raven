package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenMorphToggleIcon
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.media.playback.PlayerSessionController
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.VideoStream
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** 播放器播放参数 Sheet 层：倍速、清晰度、A-B 循环、睡眠定时、书签编辑与标签操作。从 `PlayerSheets.kt` 拆出，包名与 `testTag` 契约不变。 */

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerSpeedSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onResetToDefault: () -> Unit,
) {
    var sliderSpeed by remember(uiState.effectivePlaybackSpeed) {
        mutableFloatStateOf(uiState.effectivePlaybackSpeed)
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放倍速",
        subtitle = if (uiState.sessionUserSpeed != null) {
            "当前为本次会话倍速，优先于站点默认 (${formatSpeedLabel(uiState.playbackPreferences.defaultSpeed)})"
        } else {
            "当前跟随站点默认倍速"
        },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_SPEED_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PlayerViewModel.SPEED_PRESETS.forEach { preset ->
                    RavenFilterChip(
                        label = formatSpeedLabel(preset),
                        selected = kotlin.math.abs(uiState.effectivePlaybackSpeed - preset) < 0.01f,
                        onClick = { onSelectSpeed(preset) },
                    )
                }
            }

            RavenGroupedSection(title = "精细调节") {
                RavenGroupedSliderRow(
                    title = "当前倍速",
                    value = sliderSpeed,
                    onValueChange = { raw ->
                        val snapped = snapFloatToStep(
                            raw,
                            0.05f,
                            PlayerSessionController.MIN_SPEED,
                            PlayerSessionController.MAX_SPEED,
                        )
                        sliderSpeed = snapped
                        onSelectSpeed(snapped)
                    },
                    valueLabel = formatSpeedLabel(sliderSpeed),
                    icon = Icons.Rounded.Speed,
                    valueRange = PlayerSessionController.MIN_SPEED..PlayerSessionController.MAX_SPEED,
                )
                if (uiState.sessionUserSpeed != null) {
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "恢复站点默认倍速",
                        value = formatSpeedLabel(uiState.playbackPreferences.defaultSpeed),
                        icon = Icons.Rounded.RestartAlt,
                        onClick = onResetToDefault,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerQualitySheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSelectQuality: (VideoStream, Boolean) -> Unit,
) {
    val colors = LocalRavenColors.current
    var saveAsSiteDefault by remember { mutableStateOf(false) }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "清晰度选择",
        subtitle = "当前：${uiState.activeQualityLabel}",
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_QUALITY_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RavenGroupedSection {
                RavenGroupedSwitchRow(
                    title = "设为该站点默认清晰度",
                    checked = saveAsSiteDefault,
                    onCheckedChange = { saveAsSiteDefault = it },
                )
            }

            RavenGroupedSection(title = "可用视频流") {
                uiState.availableStreams.forEachIndexed { index, stream ->
                    if (index > 0) RavenGroupedDivider()
                    val isCurrent = uiState.currentStream?.url == stream.url &&
                        uiState.currentStream.quality == stream.quality
                    val label = stream.label.ifBlank { stream.quality.ifBlank { "默认流" } }
                    val meta = buildList {
                        if (stream.isHls) add("HLS") else add("MP4")
                        stream.bandwidthBps?.takeIf { it > 0L }?.let { bps ->
                            add("${bps / 1_000L} kbps")
                        }
                        if (stream.isPreviewOnly) add("预览")
                    }.joinToString(" · ")
                    RavenGroupedRow(
                        title = label,
                        subtitle = meta,
                        onClick = { onSelectQuality(stream, saveAsSiteDefault) },
                        trailingContent = if (isCurrent) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "当前清晰度",
                                    tint = colors.crimson,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerAbLoopSheet(
    uiState: PlayerUiState,
    currentPositionMsProvider: () -> Long,
    onDismiss: () -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onJumpToLoopA: () -> Unit,
    onSaveSegment: () -> Unit,
    onClearLoop: () -> Unit,
    onTogglePlayPause: () -> Unit = {},
    onSeekBy: (Long) -> Unit = {},
) {
    val loop = uiState.loopRange
    // `uiState.positionMs` is zeroed by the structural (WhileSubscribed) state, so it reads 00:00
    // whenever the controls have been hidden. Track the live position reactively instead.
    val livePositionMs by produceState(initialValue = currentPositionMsProvider()) {
        while (true) {
            value = currentPositionMsProvider()
            delay(AB_LOOP_LABEL_REFRESH_MS)
        }
    }
    val currentLabel = RavenFormatters.formatDurationMs(livePositionMs)

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "A-B 片段循环",
        subtitle = when {
            loop.isActive -> "循环区间：${RavenFormatters.formatDurationMs(loop.startMs)} → ${RavenFormatters.formatDurationMs(loop.endMs)}"
            loop.hasStart -> "已设定 A 点：${RavenFormatters.formatDurationMs(loop.startMs)}，请继续设定 B 点"
            else -> "手动拖出循环区间外将自动清除 A-B 循环"
        },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_AB_LOOP_SHEET),
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // P1-V7: Built-in play/pause + ±1s / ±5s nudge controls so A/B points can be tuned in one sheet.
            RavenGroupedSection(title = "当前进度微调 · $currentLabel") {
                RavenGroupedRow(
                    title = if (uiState.isPlaying) "暂停播放" else "继续播放",
                    value = currentLabel,
                    icon = if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    onClick = onTogglePlayPause,
                )
                RavenGroupedDivider()
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(-5_000L to "-5s", -1_000L to "-1s", 1_000L to "+1s", 5_000L to "+5s").forEach { (delta, label) ->
                        RavenFilterChip(
                            label = label,
                            selected = false,
                            onClick = { onSeekBy(delta) },
                        )
                    }
                }
            }

            RavenGroupedSection {
                RavenGroupedRow(
                    title = "设当前位置为 A 点",
                    value = if (loop.hasStart) RavenFormatters.formatDurationMs(loop.startMs) else currentLabel,
                    icon = Icons.Rounded.Repeat,
                    onClick = onSetLoopA,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "设当前位置为 B 点",
                    subtitle = "需比 A 点至少晚 1 秒",
                    value = if (loop.isActive) RavenFormatters.formatDurationMs(loop.endMs) else currentLabel,
                    icon = Icons.Rounded.Repeat,
                    enabled = loop.hasStart,
                    onClick = onSetLoopB,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "跳转到 A 点",
                    icon = Icons.Rounded.PlayArrow,
                    enabled = loop.hasStart,
                    onClick = {
                        onJumpToLoopA()
                        onDismiss()
                    },
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "保存为片段书签",
                    icon = Icons.Rounded.BookmarkAdd,
                    enabled = loop.isActive,
                    onClick = onSaveSegment,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "清除 A-B 循环",
                    icon = Icons.Rounded.RestartAlt,
                    destructive = true,
                    enabled = loop.hasStart,
                    onClick = {
                        onClearLoop()
                        onDismiss()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerSleepTimerSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSetMinutes: (Int) -> Unit,
    onCancelTimer: () -> Unit,
) {
    val colors = LocalRavenColors.current
    var customMinutes by remember {
        mutableIntStateOf(
            uiState.sleepTimer.durationMinutes.takeIf { it in 1..180 } ?: 20,
        )
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "睡眠定时",
        subtitle = if (uiState.sleepTimer.isActive) {
            "剩余 ${uiState.sleepTimer.formattedRemaining} 后自动暂停播放"
        } else {
            "支持预设或自定义 1–180 分钟"
        },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_SLEEP_TIMER_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (uiState.sleepTimer.isActive) {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = "定时运行中",
                        value = uiState.sleepTimer.formattedRemaining,
                        icon = Icons.Rounded.Bedtime,
                        iconTint = colors.crimson,
                    )
                    RavenGroupedDivider(insetWithIcon = true)
                    RavenGroupedRow(
                        title = "取消睡眠定时",
                        destructive = true,
                        onClick = onCancelTimer,
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PlayerViewModel.SLEEP_TIMER_PRESETS_MINUTES.forEach { preset ->
                    RavenFilterChip(
                        label = "${preset} 分钟",
                        selected = uiState.sleepTimer.isActive && uiState.sleepTimer.durationMinutes == preset,
                        onClick = { onSetMinutes(preset) },
                    )
                }
            }

            RavenGroupedSection(title = "自定义时长 (1–180 分钟)") {
                RavenGroupedSliderRow(
                    title = "定时暂停",
                    value = customMinutes.toFloat(),
                    onValueChange = { raw ->
                        customMinutes = raw.roundToInt().coerceIn(
                            PlayerViewModel.MIN_SLEEP_MINUTES,
                            PlayerViewModel.MAX_SLEEP_MINUTES,
                        )
                    },
                    valueLabel = "${customMinutes} 分钟",
                    icon = Icons.Rounded.Bedtime,
                    valueRange = PlayerViewModel.MIN_SLEEP_MINUTES.toFloat()..PlayerViewModel.MAX_SLEEP_MINUTES.toFloat(),
                )
            }

            RavenPrimaryButton(
                text = "开启 ${customMinutes} 分钟定时",
                onClick = { onSetMinutes(customMinutes) },
                modifier = Modifier.fillMaxWidth(),
                variant = RavenPrimaryButtonVariant.Cta,
                contentPadding = PaddingValues(vertical = 13.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerBookmarkEditorSheet(
    editing: TimeBookmark?,
    positionMs: Long,
    endPositionMs: Long?,
    existingGroups: List<String>,
    onDismiss: () -> Unit,
    onSave: (label: String, groupName: String) -> Unit,
) {
    val colors = LocalRavenColors.current
    var label by remember(editing?.id, positionMs) { mutableStateOf(editing?.label.orEmpty()) }
    var groupName by remember(editing?.id, positionMs) { mutableStateOf(editing?.groupName.orEmpty()) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.crimson,
        unfocusedBorderColor = colors.outlineSubtle,
        focusedTextColor = colors.inkPrimary,
        unfocusedTextColor = colors.inkPrimary,
        focusedLabelColor = colors.crimson,
        unfocusedLabelColor = colors.inkSecondary,
        cursorColor = colors.crimson,
    )

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = if (endPositionMs == null) {
            if (editing == null) "添加时间书签" else "编辑时间书签"
        } else {
            if (editing == null) "添加片段书签" else "编辑片段书签"
        },
        subtitle = formatBookmarkPosition(positionMs, endPositionMs),
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_BOOKMARK_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("书签备注（可选）") },
                placeholder = { Text("例如：精彩片段、高能节点") },
                singleLine = false,
                maxLines = 3,
                colors = fieldColors,
                shape = RavenShapes.ControlShape,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = groupName,
                onValueChange = { groupName = it },
                label = { Text("分组名称（可选）") },
                placeholder = { Text("例如：章节、名场面") },
                singleLine = true,
                colors = fieldColors,
                shape = RavenShapes.ControlShape,
                modifier = Modifier.fillMaxWidth(),
            )

            if (existingGroups.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    existingGroups.forEach { group ->
                        RavenFilterChip(
                            label = group,
                            selected = groupName.equals(group, ignoreCase = true),
                            onClick = { groupName = group },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            RavenPrimaryButton(
                text = "保存时间书签",
                onClick = { onSave(label, groupName) },
                modifier = Modifier.fillMaxWidth(),
                variant = RavenPrimaryButtonVariant.Cta,
                contentPadding = PaddingValues(vertical = 13.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTagActionsSheet(
    tag: PlayerTagDisplay,
    blockTagsGlobally: Boolean,
    onDismiss: () -> Unit,
    onOpenTagFeed: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleBlocked: () -> Unit,
    onSaveCustomTranslation: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    var isEditingTranslation by remember(tag.tag.slug, tag.tag.namespace) { mutableStateOf(false) }
    var editedChineseName by remember(tag.tag.slug, tag.tag.namespace, tag.translatedLabel) {
        mutableStateOf(tag.translatedLabel.orEmpty())
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = tag.displayLabel,
        subtitle = tag.tag.slug.takeIf { it != tag.displayLabel && it.isNotBlank() },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_TAG_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenGroupedSection {
                RavenGroupedRow(
                    title = "查看该标签下的作品",
                    icon = Icons.Rounded.Tag,
                    showChevron = true,
                    onClick = onOpenTagFeed,
                )
                RavenGroupedDivider(insetWithIcon = true)
                PlayerMorphGroupedRow(
                    title = if (tag.isSubscribed) "取消订阅标签更新" else "订阅标签更新",
                    iconBadgeModifier = Modifier.ravenBurstFeedback(
                        trigger = tag.isSubscribed,
                        burstColor = colors.crimson,
                    ),
                    leadingIcon = {
                        RavenMorphToggleIcon(
                            active = tag.isSubscribed,
                            activeGlyph = RavenMorphIcons.BellActive,
                            inactiveGlyph = RavenMorphIcons.BellOutline,
                            activeTint = colors.crimson,
                            inactiveTint = colors.inkPrimary,
                            size = 18.dp,
                            springPreset = MorphSpringPreset.BOUNCY,
                        )
                    },
                    onClick = onToggleFavorite,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "编辑中文译名",
                    subtitle = tag.translatedLabel?.let { "当前译名：$it" } ?: "为该标签自定义中文译名并立即全局生效",
                    icon = Icons.Rounded.Translate,
                    iconTint = if (isEditingTranslation) colors.crimson else colors.inkPrimary,
                    onClick = { isEditingTranslation = !isEditingTranslation },
                    modifier = Modifier.testTag("player_tag_edit_translation_row"),
                )
                if (isEditingTranslation) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = editedChineseName,
                            onValueChange = { editedChineseName = it },
                            label = { Text("中文译名") },
                            placeholder = { Text("输入该标签的中文译名") },
                            singleLine = true,
                            shape = RavenShapes.ControlShape,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.crimson,
                                unfocusedBorderColor = colors.outlineSubtle,
                                focusedTextColor = colors.inkPrimary,
                                unfocusedTextColor = colors.inkPrimary,
                                focusedLabelColor = colors.crimson,
                                unfocusedLabelColor = colors.inkSecondary,
                                cursorColor = colors.crimson,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("player_tag_edit_translation_field"),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RavenSecondaryButton(
                                text = "取消",
                                onClick = { isEditingTranslation = false },
                                modifier = Modifier.weight(1f),
                                size = RavenButtonSize.Small,
                                variant = RavenSecondaryButtonVariant.Muted,
                                maxLines = 2,
                            )
                            RavenPrimaryButton(
                                text = "保存译名",
                                onClick = {
                                    onSaveCustomTranslation(editedChineseName)
                                    isEditingTranslation = false
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("player_tag_edit_translation_save"),
                                enabled = editedChineseName.trim().isNotEmpty(),
                                size = RavenButtonSize.Small,
                                variant = RavenPrimaryButtonVariant.Cta,
                                maxLines = 2,
                            )
                        }
                    }
                }
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = when {
                        tag.isBlocked -> "取消屏蔽该标签"
                        blockTagsGlobally -> "全局屏蔽该标签"
                        else -> "在当前站点屏蔽该标签"
                    },
                    subtitle = when {
                        tag.isBlocked -> "当前已被过滤隐藏，点击立即解除屏蔽"
                        blockTagsGlobally -> "屏蔽后将在全部站点自动过滤相关作品与搜索结果"
                        else -> "屏蔽后将过滤当前站点包含该标签的推荐和列表项"
                    },
                    icon = Icons.Rounded.Block,
                    destructive = !tag.isBlocked,
                    onClick = onToggleBlocked,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSkipRuleSheet(
    uiState: PlayerUiState,
    currentPositionMsProvider: () -> Long,
    onDismiss: () -> Unit,
    onSave: (introStartSeconds: Int, introEndSeconds: Int, outroDurationSeconds: Int, autoSkip: Boolean) -> Unit,
    onClear: () -> Unit,
) {
    val existing = uiState.activeSkipRule
    var introStartSec by remember(existing) {
        mutableIntStateOf(((existing?.introStartMs ?: 0L) / 1_000L).toInt().coerceIn(0, 300))
    }
    var introEndSec by remember(existing) {
        mutableIntStateOf(((existing?.introEndMs ?: 0L) / 1_000L).toInt().coerceIn(0, 300))
    }
    var outroSec by remember(existing) {
        mutableIntStateOf(((existing?.outroStartMs ?: 0L) / 1_000L).toInt().coerceIn(0, 300))
    }
    var autoSkip by remember(existing) {
        mutableStateOf(existing?.autoSkip ?: false)
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "片头 / 片尾跳过规则",
        subtitle = "纯本地离线保存，按同系列标题自动复用，绝不上传任何播放记录",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RavenGroupedSection(title = "片头跳过区间") {
                RavenGroupedSliderRow(
                    title = "片头开始",
                    value = introStartSec.toFloat(),
                    onValueChange = { raw ->
                        val next = ((raw / 5f).roundToInt() * 5).coerceIn(0, 180)
                        introStartSec = next
                        if (introEndSec in 1..next) introEndSec = (next + 5).coerceAtMost(300)
                    },
                    valueLabel = "${introStartSec} 秒",
                    icon = Icons.Rounded.SkipNext,
                    valueRange = 0f..180f,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedSliderRow(
                    title = "片头结束（0 秒即禁用）",
                    value = introEndSec.toFloat(),
                    onValueChange = { raw ->
                        val next = ((raw / 5f).roundToInt() * 5).coerceIn(0, 300)
                        introEndSec = if (next > 0 && next <= introStartSec) (introStartSec + 5).coerceAtMost(300) else next
                    },
                    valueLabel = if (introEndSec > 0) "${introEndSec} 秒" else "关闭",
                    icon = Icons.Rounded.SkipNext,
                    valueRange = 0f..300f,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "以当前进度设为片头结束",
                    value = RavenFormatters.formatDurationMs(currentPositionMsProvider()),
                    icon = Icons.Rounded.PlayArrow,
                    onClick = {
                        val sec = (currentPositionMsProvider() / 1_000L).toInt().coerceIn(5, 300)
                        if (sec <= introStartSec) introStartSec = 0
                        introEndSec = sec
                    },
                )
            }

            RavenGroupedSection(title = "片尾跳过与行为") {
                RavenGroupedSliderRow(
                    title = "片尾提前提示时长",
                    subtitle = "距离视频结束还剩该秒数时浮现「跳过片尾」胶囊",
                    value = outroSec.toFloat(),
                    onValueChange = { raw ->
                        outroSec = ((raw / 5f).roundToInt() * 5).coerceIn(0, 300)
                    },
                    valueLabel = if (outroSec > 0) "末尾 ${outroSec} 秒" else "关闭",
                    icon = Icons.Rounded.SkipNext,
                    valueRange = 0f..300f,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedSwitchRow(
                    title = "命中片头时自动跳过",
                    subtitle = "关闭时在右下角浮现毛玻璃「跳过片头」胶囊供手动点按",
                    checked = autoSkip,
                    onCheckedChange = { autoSkip = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (existing != null) {
                    RavenSecondaryButton(
                        text = "清除规则",
                        onClick = onClear,
                        modifier = Modifier.weight(1f),
                        variant = RavenSecondaryButtonVariant.Muted,
                    )
                }
                RavenPrimaryButton(
                    text = "保存本地规则",
                    onClick = { onSave(introStartSec, introEndSec, outroSec, autoSkip) },
                    modifier = Modifier.weight(1f),
                    variant = RavenPrimaryButtonVariant.Cta,
                    contentPadding = PaddingValues(vertical = 13.dp),
                )
            }
        }
    }
}
