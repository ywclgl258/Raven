package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.MediaDateParser
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.theme.LocalRavenColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DateRangeHint(
    fromInput: String,
    toInput: String,
    validation: DateRangeValidation,
    todayIso: String,
) {
    val colors = LocalRavenColors.current
    val hintText = when {
        !validation.fromValid || !validation.toValid ->
            "请按 YYYY-MM-DD 格式填写有效日期，或直接输入 8 位数字（如 ${todayIso.replace("-", "")}）"
        validation.isRangeInverted -> "开始日期不能晚于结束日期，请调整后再应用"
        fromInput.isBlank() && toInput.isBlank() -> "设置后仅展示发布日期在选定范围内的作品"
        else -> "仅展示 ${fromInput.ifBlank { "最早" }} 至 ${toInput.ifBlank { "今天" }} 之间的作品"
    }
    Text(
        text = hintText,
        style = MaterialTheme.typography.bodySmall,
        color = if (!validation.canApply) colors.error else colors.inkTertiary,
    )
}

/**
 * Shared published date-range editor (`不限 / 近7天 / 近30天 / 近半年 / 近一年` + `YYYY-MM-DD` bounds).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DateRangeFilterEditorBlock(
    fromInput: String,
    toInput: String,
    onFromChange: (String) -> Unit,
    onToChange: (String) -> Unit,
    onPreset: (from: String, to: String) -> Unit,
) {
    val colors = LocalRavenColors.current
    val todayDay = remember { MediaDateParser.currentUtcEpochDay() }
    val todayIso = remember(todayDay) { MediaDateParser.formatEpochDayToIso(todayDay) }
    val presets = remember(todayDay, todayIso) {
        listOf(
            Triple("不限", "", ""),
            Triple("近 7 天", MediaDateParser.formatEpochDayToIso(todayDay - 6L), todayIso),
            Triple("近 30 天", MediaDateParser.formatEpochDayToIso(todayDay - 29L), todayIso),
            Triple("近半年", MediaDateParser.formatEpochDayToIso(todayDay - 182L), todayIso),
            Triple("近一年", MediaDateParser.formatEpochDayToIso(todayDay - 364L), todayIso),
        )
    }

    val validation = validateDateRangeInputs(fromInput, toInput)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            presets.forEach { (label, presetFrom, presetTo) ->
                val selected = fromInput.trim() == presetFrom && toInput.trim() == presetTo
                RavenFilterChip(
                    label = label,
                    selected = selected,
                    onClick = { onPreset(presetFrom, presetTo) },
                )
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = if (LocalDensity.current.fontScale >= 1.5f) 1 else 2,
        ) {
            CompactSheetTextField(
                value = fromInput,
                onValueChange = { raw -> onFromChange(normalizeDateRangeInput(raw)) },
                placeholder = "开始 YYYY-MM-DD",
                keyboardType = KeyboardType.Ascii,
                modifier = Modifier
                    .weight(1f)
                    .testTag("date_range_from_input"),
            )
            CompactSheetTextField(
                value = toInput,
                onValueChange = { raw -> onToChange(normalizeDateRangeInput(raw)) },
                placeholder = "结束 YYYY-MM-DD",
                keyboardType = KeyboardType.Ascii,
                modifier = Modifier
                    .weight(1f)
                    .testTag("date_range_to_input"),
            )
        }

        DateRangeHint(fromInput, toInput, validation, todayIso)
    }
}
