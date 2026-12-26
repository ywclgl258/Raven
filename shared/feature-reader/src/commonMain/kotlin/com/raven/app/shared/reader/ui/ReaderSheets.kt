package com.raven.app.shared.reader.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.raven.app.shared.designsystem.component.RavenBottomSheet
import com.raven.app.shared.designsystem.component.RavenDivider
import com.raven.app.shared.designsystem.component.RavenFilterChip
import com.raven.app.shared.designsystem.component.RavenIcon
import com.raven.app.shared.designsystem.component.RavenIconButton
import com.raven.app.shared.designsystem.component.RavenListItem
import com.raven.app.shared.designsystem.component.RavenSliderRow
import com.raven.app.shared.designsystem.component.RavenSwitchRow
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.reader.model.ReaderChapterItem
import com.raven.app.shared.reader.model.ReaderColorFilter
import com.raven.app.shared.reader.model.ReaderFit
import com.raven.app.shared.reader.model.ReaderMode
import com.raven.app.shared.reader.model.ReaderPreferencesState
import kotlin.math.roundToInt

/** Adaptive HarmonyOS v5.0 sheet configuring reader mode, fit, color filter, and spread rules. */
@Composable
fun ReaderPreferencesSheet(
    prefs: ReaderPreferencesState,
    onUpdate: ((ReaderPreferencesState) -> ReaderPreferencesState) -> Unit,
    onDismiss: () -> Unit,
) {
    RavenBottomSheet(onDismissRequest = onDismiss, title = "阅读设置") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
        ) {
            ModeSelectorRow(prefs.mode) { mode -> onUpdate { it.copy(mode = mode) } }
            FitSelectorRow(prefs.fit) { fit -> onUpdate { it.copy(fit = fit) } }
            ColorFilterSection(prefs = prefs, onUpdate = onUpdate)
            RavenDivider()
            if (prefs.mode == ReaderMode.SPREAD) {
                SpreadPreferencesSection(prefs = prefs, onUpdate = onUpdate)
            } else if (prefs.mode == ReaderMode.STRIP) {
                RavenSliderRow(
                    title = "条漫页间距",
                    value = prefs.stripPageGapDp.toFloat(),
                    valueRange = 0f..32f,
                    valueLabel = "${prefs.stripPageGapDp}dp",
                    onValueChange = { value -> onUpdate { it.copy(stripPageGapDp = value.roundToInt()) } },
                )
            }
        }
    }
}

/** Adaptive HarmonyOS v5.0 chapter picker sheet highlighting the active chapter. */
@Composable
fun ReaderChaptersSheet(
    chapters: List<ReaderChapterItem>,
    activeChapterId: String,
    onSelectChapter: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(onDismissRequest = onDismiss, title = "章节目录") {
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
            items(items = chapters, key = { it.id }) { chapter ->
                val selected = chapter.id == activeChapterId
                RavenListItem(
                    title = chapter.title,
                    subtitle = if (chapter.pageCount > 0) "${chapter.pageCount} 页" else null,
                    leadingIcon = if (selected) RavenIcons.Check else RavenIcons.Comic,
                    trailingContent = if (selected) {
                        {
                            RavenIcon(
                                imageVector = RavenIcons.Play,
                                contentDescription = "当前章节",
                                tint = colors.brandText,
                            )
                        }
                    } else {
                        null
                    },
                    onClick = { onSelectChapter(chapter.id) },
                )
            }
        }
    }
}

@Composable
private fun ModeSelectorRow(
    selected: ReaderMode,
    onSelect: (ReaderMode) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
        Text("阅读模式", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        ) {
            ReaderMode.entries.forEach { mode ->
                RavenFilterChip(
                    label = mode.label,
                    selected = mode == selected,
                    onClick = { onSelect(mode) },
                )
            }
        }
    }
}

@Composable
private fun FitSelectorRow(
    selected: ReaderFit,
    onSelect: (ReaderFit) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
        Text("缩放适配", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        ) {
            ReaderFit.entries.forEach { fit ->
                RavenFilterChip(
                    label = fit.label,
                    selected = fit == selected,
                    onClick = { onSelect(fit) },
                )
            }
        }
    }
}

@Composable
private fun ColorFilterSection(
    prefs: ReaderPreferencesState,
    onUpdate: ((ReaderPreferencesState) -> ReaderPreferencesState) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline)) {
        Text("色彩滤镜", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        ) {
            ReaderColorFilter.entries.forEach { filter ->
                RavenFilterChip(
                    label = filter.label,
                    selected = filter == prefs.colorFilter,
                    onClick = {
                        val defaultIntensity = if (filter != ReaderColorFilter.NONE && prefs.colorFilterIntensity == 0) {
                            60
                        } else {
                            prefs.colorFilterIntensity
                        }
                        onUpdate { it.copy(colorFilter = filter, colorFilterIntensity = defaultIntensity) }
                    },
                )
            }
        }
        if (prefs.colorFilter != ReaderColorFilter.NONE) {
            RavenSliderRow(
                title = "滤镜强度",
                value = prefs.colorFilterIntensity.toFloat(),
                valueRange = 0f..100f,
                valueLabel = "${prefs.colorFilterIntensity}%",
                onValueChange = { value ->
                    onUpdate { it.copy(colorFilterIntensity = value.roundToInt()) }
                },
            )
        }
    }
}

@Composable
private fun SpreadPreferencesSection(
    prefs: ReaderPreferencesState,
    onUpdate: ((ReaderPreferencesState) -> ReaderPreferencesState) -> Unit,
) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight)) {
        RavenSwitchRow(
            title = "封面参与双页配对",
            subtitle = "关闭后第 1 页单独显示",
            checked = prefs.combineCover,
            onCheckedChange = { checked -> onUpdate { it.copy(combineCover = checked) } },
        )
        RavenSwitchRow(
            title = "宽图独占单页",
            subtitle = "横版跨页图自动单独呈现",
            checked = prefs.spreadSoloWidePages,
            onCheckedChange = { checked -> onUpdate { it.copy(spreadSoloWidePages = checked) } },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("起始偏移页数", style = MaterialTheme.typography.bodyLarge, color = colors.inkPrimary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RavenIconButton(
                    icon = RavenIcons.ZoomOut,
                    contentDescription = "减少偏移",
                    enabled = prefs.spreadPageOffset > 0,
                    onClick = {
                        onUpdate { it.copy(spreadPageOffset = (it.spreadPageOffset - 1).coerceAtLeast(0)) }
                    },
                )
                Text(
                    text = "${prefs.spreadPageOffset}",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.brandText,
                )
                RavenIconButton(
                    icon = RavenIcons.ZoomIn,
                    contentDescription = "增加偏移",
                    onClick = { onUpdate { it.copy(spreadPageOffset = it.spreadPageOffset + 1) } },
                )
            }
        }
    }
}
