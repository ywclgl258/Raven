package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.model.AdvancedFilterField

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedFilterDraft.ReleaseFields(
    supportedFilters: Set<AdvancedFilterField>,
    audio: Boolean,
) {
    if (AdvancedFilterField.BRAND in supportedFilters) {
        RavenGroupedSection(title = if (audio) "社团" else "厂商 / 品牌") {
            CompactSheetTextField(
                value = brandInput,
                onValueChange = { brandInput = it },
                placeholder = "例如社团或制作社名称",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            )
        }
    }

    if (AdvancedFilterField.YEAR in supportedFilters || AdvancedFilterField.MONTH in supportedFilters) {
        RavenGroupedSection(title = "发行时间") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (AdvancedFilterField.YEAR in supportedFilters) {
                    CompactSheetTextField(
                        value = yearInput,
                        onValueChange = { raw -> yearInput = raw.filter(Char::isDigit).take(4) },
                        placeholder = "年份（如 2025）",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (AdvancedFilterField.MONTH in supportedFilters) {
                    CompactSheetTextField(
                        value = monthInput,
                        onValueChange = { raw -> monthInput = raw.filter(Char::isDigit).take(2) },
                        placeholder = "月份（1-12）",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedFilterDraft.DurationFields(
    supportedFilters: Set<AdvancedFilterField>,
) {
    if (AdvancedFilterField.DURATION in supportedFilters) {
        RavenGroupedSection(title = "视频时长（分钟）") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CompactSheetTextField(
                        value = minDurInput,
                        onValueChange = { raw -> minDurInput = raw.filter(Char::isDigit).take(4) },
                        placeholder = "最短（分）",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f),
                    )
                    CompactSheetTextField(
                        value = maxDurInput,
                        onValueChange = { raw -> maxDurInput = raw.filter(Char::isDigit).take(4) },
                        placeholder = "最长（分）",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 15, 30, 60).forEach { mins ->
                        RavenFilterChip(
                            label = "≥ ${mins} 分",
                            selected = minDurInput == mins.toString() && maxDurInput.isEmpty(),
                            onClick = {
                                minDurInput = if (minDurInput == mins.toString()) "" else mins.toString()
                                maxDurInput = ""
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedFilterDraft.PageFields(
    supportedFilters: Set<AdvancedFilterField>,
) {
    if (AdvancedFilterField.PAGES in supportedFilters) {
        RavenGroupedSection(title = "页数范围") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CompactSheetTextField(
                        value = minPagesInput,
                        onValueChange = { raw -> minPagesInput = raw.filter(Char::isDigit).take(5) },
                        placeholder = "最少页数",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f),
                    )
                    CompactSheetTextField(
                        value = maxPagesInput,
                        onValueChange = { raw -> maxPagesInput = raw.filter(Char::isDigit).take(5) },
                        placeholder = "最多页数",
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.weight(1f),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(20, 50, 100).forEach { pages ->
                        RavenFilterChip(
                            label = "≥ ${pages}P",
                            selected = minPagesInput == pages.toString() && maxPagesInput.isEmpty(),
                            onClick = {
                                minPagesInput = if (minPagesInput == pages.toString()) "" else pages.toString()
                                maxPagesInput = ""
                            },
                        )
                    }
                }
            }
        }
    }
}
