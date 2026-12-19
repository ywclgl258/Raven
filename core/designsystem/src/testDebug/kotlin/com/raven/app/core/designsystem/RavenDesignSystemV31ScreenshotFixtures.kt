package com.raven.app.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButton
import com.raven.app.core.designsystem.component.RavenButtonConfig
import com.raven.app.core.designsystem.component.RavenButtonEmphasis
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenButtonTone
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenStyledTextField
import com.raven.app.core.designsystem.component.RavenTag
import com.raven.app.core.designsystem.component.RavenTextFieldConfig
import com.raven.app.core.designsystem.component.RavenTextFieldState
import com.raven.app.core.designsystem.component.RavenTextFieldVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun SurfaceRampFixture() {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("HarmonyOS Surface Ramp", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
        SurfaceSwatch("Canvas", colors.canvas, colors.hairline, colors.inkPrimary)
        SurfaceSwatch("Surface 1 · Primary Card", colors.surface1, colors.hairline, colors.inkPrimary)
        SurfaceSwatch("Surface 2 · Input / Sheet", colors.surface2, colors.controlStroke, colors.inkPrimary)
        SurfaceSwatch("Surface 3 · Selected / Raised", colors.surface3, colors.hairline, colors.inkPrimary)
        Text("Status Containers & Strokes", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            StatusChipSwatch("Success", colors.successContainer, colors.onSuccessContainer, Modifier.weight(1f))
            StatusChipSwatch("Warning", colors.warningContainer, colors.onWarningContainer, Modifier.weight(1f))
            StatusChipSwatch("Error", colors.errorContainer, colors.onErrorContainer, Modifier.weight(1f))
        }
        SurfaceSwatch("ControlStroke (1.5dp)", colors.surface2, colors.controlStroke, colors.inkSecondary)
        SurfaceSwatch("FocusRing (1.5dp)", colors.surface2, colors.focusRing, colors.crimsonText)
    }
}

@Composable
private fun SurfaceSwatch(label: String, fill: Color, stroke: Color, ink: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(fill)
            .border(1.dp, stroke, RavenShapes.ControlShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = ink)
    }
}

@Composable
private fun StatusChipSwatch(label: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RavenShapes.SmallShape)
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = fg)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ButtonMatrixFixture() {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("2-Axis RavenButton Matrix", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RavenButton("High Brand", {}, emphasis = RavenButtonEmphasis.High, tone = RavenButtonTone.Brand)
            RavenButton("High Inverse", {}, emphasis = RavenButtonEmphasis.High, tone = RavenButtonTone.Inverse)
            RavenButton("High Danger", {}, emphasis = RavenButtonEmphasis.High, tone = RavenButtonTone.Danger)
            RavenButton("Med Brand", {}, emphasis = RavenButtonEmphasis.Medium, tone = RavenButtonTone.Brand)
            RavenButton("Med Neutral", {}, emphasis = RavenButtonEmphasis.Medium, tone = RavenButtonTone.Neutral)
            RavenButton("Med Danger", {}, emphasis = RavenButtonEmphasis.Medium, tone = RavenButtonTone.Danger)
            RavenButton("Low Brand", {}, emphasis = RavenButtonEmphasis.Low, tone = RavenButtonTone.Brand)
            RavenButton("Low Neutral", {}, emphasis = RavenButtonEmphasis.Low, tone = RavenButtonTone.Neutral)
        }
        Text("Loading & Toggle States", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RavenButton(
                text = "同步中",
                onClick = {},
                size = RavenButtonSize.Small,
                config = RavenButtonConfig(loading = true),
            )
            RavenButton(
                text = "已收藏",
                onClick = {},
                emphasis = RavenButtonEmphasis.Medium,
                tone = RavenButtonTone.Neutral,
                size = RavenButtonSize.Small,
                config = RavenButtonConfig(selected = true),
            )
            RavenButton(
                text = "未启用",
                onClick = {},
                size = RavenButtonSize.Small,
                config = RavenButtonConfig(enabled = false),
            )
        }
    }
}

@Composable
internal fun StyledTextFieldFixture() {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("RavenStyledTextField Variants", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
        RavenStyledTextField(
            value = "Raven Obsidian",
            onValueChange = {},
            variant = RavenTextFieldVariant.SingleLine,
            modifier = Modifier.fillMaxWidth(),
            config = RavenTextFieldConfig(label = "片单名称", placeholder = "输入名称"),
        )
        RavenStyledTextField(
            value = "secret-pass",
            onValueChange = {},
            variant = RavenTextFieldVariant.Password,
            modifier = Modifier.fillMaxWidth(),
            config = RavenTextFieldConfig(label = "访问密钥"),
        )
        RavenStyledTextField(
            value = "bad-url",
            onValueChange = {},
            variant = RavenTextFieldVariant.Url,
            modifier = Modifier.fillMaxWidth(),
            config = RavenTextFieldConfig(label = "WebDAV 地址", errorText = "请输入以 https:// 开头的有效链接"),
        )
        RavenStyledTextField(
            value = "只读凭据",
            onValueChange = {},
            variant = RavenTextFieldVariant.SingleLine,
            modifier = Modifier.fillMaxWidth(),
            config = RavenTextFieldConfig(label = "锁定字段", state = RavenTextFieldState.Disabled),
        )
        RavenStyledTextField(
            value = "支持多行备注输入与字数统计。",
            onValueChange = {},
            variant = RavenTextFieldVariant.MultiLine,
            modifier = Modifier.fillMaxWidth(),
            config = RavenTextFieldConfig(label = "备注", maxChars = 120),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PillsTagsAndChipsFixture() {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("RavenStatusPill (5 Dual-Channel Tones)", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RavenStatusPill("排队中", tone = RavenStatusTone.NEUTRAL)
            RavenStatusPill(
                "热门中",
                tone = RavenStatusTone.ACCENT,
                icon = RavenIcons.Outlined.LocalFireDepartment,
            )
            RavenStatusPill("已完成", tone = RavenStatusTone.SUCCESS)
            RavenStatusPill("计费暂停", tone = RavenStatusTone.WARNING)
            RavenStatusPill("校验失败", tone = RavenStatusTone.ERROR)
        }
        Text("RavenTag (Pure Metadata)", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RavenTag("4K HDR")
            RavenTag("中文翻译")
            RavenTag("完结 · 42P")
        }
        Text("RavenFilterChip (Interactive)", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RavenFilterChip(label = "全部", selected = true, onClick = {})
            RavenFilterChip(label = "最近更新", selected = false, onClick = {})
            RavenFilterChip(label = "高分", selected = false, onClick = {}, onDismiss = {})
        }
    }
}

@Composable
internal fun GroupedRowSpecFixture() {
    RavenGroupedSection(title = "播放与存储参数") {
        RavenGroupedRow(
            title = "默认播放倍速",
            value = "1.25x",
            icon = RavenIcons.Outlined.Speed,
            showChevron = true,
            onClick = {},
            modifier = Modifier.testTag("grouped_row_speed"),
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "本地缓存占用",
            value = "1.5 MB / 2.4 GB",
            icon = RavenIcons.Outlined.Memory,
            showChevron = true,
            onClick = {},
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "上次同步时间",
            value = "2024-01-15 20:30",
            icon = RavenIcons.Outlined.History,
            showChevron = true,
            onClick = {},
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "屏蔽标签策略",
            value = "3 个中文标签",
            icon = RavenIcons.Outlined.FilterList,
            showChevron = true,
            onClick = {},
        )
    }
}
