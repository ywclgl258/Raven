@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.reader.novel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.NovelReaderTheme
import com.raven.app.core.designsystem.theme.RavenShapes
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun NovelSettingsBottomSheet(
    typography: NovelTypographySettings,
    display: NovelReaderDisplay,
    activeTab: Int,
    onSelectTab: (Int) -> Unit,
    onUpdateTypography: ((NovelTypographySettings) -> NovelTypographySettings) -> Unit,
    onSelectFontFamily: (NovelFontFamily) -> Unit,
    onSelectPageAnimation: (NovelPageAnimation) -> Unit,
    onDismiss: () -> Unit,
) {
    val tabs = remember { listOf(0 to "排版", 1 to "主题", 2 to "阅读", 3 to "音源") }
    RavenBottomSheet(onDismissRequest = onDismiss, title = "阅读设置") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenSegmentedTabs(
                items = tabs.map { it.first },
                selectedItem = activeTab.coerceIn(0, 3),
                labelProvider = { idx -> tabs[idx].second },
                onItemSelected = onSelectTab,
                modifier = Modifier.fillMaxWidth(),
            )
            when (activeTab.coerceIn(0, 3)) {
                0 -> NovelTypographyTab(typography, display.fontFamily, onSelectFontFamily, onUpdateTypography)
                1 -> NovelThemeTab(typography.themeId) { nextThemeId ->
                    onUpdateTypography { it.copy(themeId = nextThemeId) }
                }
                2 -> NovelReadingTab(typography, display.pageAnimation, onSelectPageAnimation, onUpdateTypography)
                else -> NovelTtsSourceTab()
            }
        }
    }
}

@Composable
private fun NovelTypographyTab(
    typography: NovelTypographySettings,
    fontFamily: NovelFontFamily,
    onSelectFontFamily: (NovelFontFamily) -> Unit,
    onUpdateTypography: ((NovelTypographySettings) -> NovelTypographySettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RavenGroupedSection(title = "字体") {
            RavenSegmentedTabs(
                items = NovelFontFamily.entries,
                selectedItem = fontFamily,
                labelProvider = { it.label },
                onItemSelected = onSelectFontFamily,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
        }
        NovelTypographyMetrics(typography, onUpdateTypography)
    }
}

@Composable
private fun NovelTypographyMetrics(
    typography: NovelTypographySettings,
    onUpdateTypography: ((NovelTypographySettings) -> NovelTypographySettings) -> Unit,
) {
    RavenGroupedSection(title = "版式参数") {
        RavenGroupedSliderRow(
            title = "正文字号",
            value = typography.fontSizeSp.toFloat(),
            onValueChange = { v -> onUpdateTypography { it.copy(fontSizeSp = v.roundToInt()) } },
            valueLabel = "${typography.fontSizeSp} sp",
            valueRange = NovelTypographySettings.MIN_FONT_SIZE_SP.toFloat()..NovelTypographySettings.MAX_FONT_SIZE_SP.toFloat(),
            steps = 13,
        )
        RavenGroupedDivider()
        RavenGroupedSliderRow(
            title = "行距倍率",
            value = typography.lineHeight,
            onValueChange = { v -> onUpdateTypography { it.copy(lineHeight = (v * 10f).roundToInt() / 10f) } },
            valueLabel = String.format(Locale.ROOT, "%.1fx", typography.lineHeight),
            valueRange = NovelTypographySettings.MIN_LINE_HEIGHT..NovelTypographySettings.MAX_LINE_HEIGHT,
            steps = 8,
        )
        RavenGroupedDivider()
        RavenGroupedSliderRow(
            title = "段落间距",
            value = typography.paragraphSpacingDp.toFloat(),
            onValueChange = { v -> onUpdateTypography { it.copy(paragraphSpacingDp = v.roundToInt()) } },
            valueLabel = "${typography.paragraphSpacingDp} dp",
            valueRange = NovelTypographySettings.MIN_PARAGRAPH_SPACING_DP.toFloat()..NovelTypographySettings.MAX_PARAGRAPH_SPACING_DP.toFloat(),
            steps = 13,
        )
        RavenGroupedDivider()
        RavenGroupedSliderRow(
            title = "首行缩进",
            value = typography.paragraphIndentChars.toFloat(),
            onValueChange = { v -> onUpdateTypography { it.copy(paragraphIndentChars = v.roundToInt()) } },
            valueLabel = if (typography.paragraphIndentChars == 0) "无缩进" else "${typography.paragraphIndentChars} 字",
            valueRange = NovelTypographySettings.MIN_PARAGRAPH_INDENT_CHARS.toFloat()..NovelTypographySettings.MAX_PARAGRAPH_INDENT_CHARS.toFloat(),
            steps = 3,
        )
        RavenGroupedDivider()
        RavenGroupedSliderRow(
            title = "左右边距",
            value = typography.horizontalMarginDp.toFloat(),
            onValueChange = { v -> onUpdateTypography { it.copy(horizontalMarginDp = v.roundToInt()) } },
            valueLabel = "${typography.horizontalMarginDp} dp",
            valueRange = NovelTypographySettings.MIN_HORIZONTAL_MARGIN_DP.toFloat()..NovelTypographySettings.MAX_HORIZONTAL_MARGIN_DP.toFloat(),
            steps = 9,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NovelThemeTab(currentThemeId: String, onSelectTheme: (String) -> Unit) {
    val colors = LocalRavenColors.current
    val selected = NovelReaderTheme.fromId(currentThemeId)
    RavenGroupedSection(title = "阅读背景主题") {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NovelReaderTheme.entries.forEach { theme ->
                val palette = theme.resolvePalette(colors)
                val isSelected = theme == selected
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.clip(RavenShapes.ControlShape).clickable { onSelectTheme(theme.id) }.padding(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(palette.swatch)
                            .border(if (isSelected) 2.dp else 0.8.dp, if (isSelected) colors.crimson else colors.hairline, CircleShape),
                    )
                    Text(
                        text = theme.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) colors.crimson else colors.inkSecondary,
                    )
                }
            }
        }
    }
}
