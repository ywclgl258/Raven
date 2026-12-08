package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences

@Composable
internal fun ReaderModePreferences(
    uiState: ReaderUiState,
    onSelectMode: (ReaderMode) -> Unit,
    onSelectFit: (ReaderFit) -> Unit,
    onStripPageGapChange: (Int) -> Unit,
    prefs: ReaderPreferences,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "阅读模式",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.inkPrimary,
        )
        ReaderPreferenceChoices(ReaderMode.entries, prefs.mode, ::readerModeLabel, onSelectMode)
        if (prefs.mode == ReaderMode.SPREAD && !uiState.isLandscapeViewport) {
            Text(
                text = "当前为竖屏，双页模式已自动回退为单页显示；旋转横屏后立即双页并排。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
        }
    }
    if (prefs.mode == ReaderMode.LTR || prefs.mode == ReaderMode.RTL) {
        RavenGroupedDivider()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "画面缩放适配",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkPrimary,
            )
            ReaderPreferenceChoices(ReaderFit.entries, prefs.fit, ::readerFitLabel, onSelectFit)
        }
    }
    if (prefs.mode == ReaderMode.STRIP) {
        RavenGroupedDivider()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "条漫页间距",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkPrimary,
            )
            ReaderPreferenceChoices(STRIP_PAGE_GAP_PRESETS_DP, prefs.stripPageGapDp, ::stripPageGapLabel, onStripPageGapChange)
        }
    }
}

@Composable
internal fun ReaderSpreadPreferences(
    onCombineCoverChange: (Boolean) -> Unit,
    onSpreadSoloWidePagesChange: (Boolean) -> Unit,
    onToggleSpreadShift: () -> Unit,
    prefs: ReaderPreferences,
    spreadRtl: Boolean = false,
    onSpreadRtlChange: (Boolean) -> Unit = {},
) {
    if (prefs.mode == ReaderMode.SPREAD) {
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "双页从右向左",
            subtitle = "日文原版漫画对页右→左排列；关闭后改为左→右（低页号在左）",
            icon = RavenIcons.AutoMirrored.MenuBook,
            checked = spreadRtl,
            onCheckedChange = onSpreadRtlChange,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "双页偏移 +1 校正",
            subtitle = "修复彩插或封面导致的左右对页错位",
            icon = RavenIcons.Outlined.ViewAgenda,
            checked = prefs.isSpreadShiftedByOne(),
            onCheckedChange = { onToggleSpreadShift() },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "双页合并封面",
            subtitle = "横屏双页时封面（第 1 页）与第 2 页并排展示",
            icon = RavenIcons.Outlined.ViewAgenda,
            checked = prefs.combineCover,
            onCheckedChange = onCombineCoverChange,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSwitchRow(
            title = "双页模式下宽图独占一屏",
            checked = prefs.spreadSoloWidePages,
            onCheckedChange = onSpreadSoloWidePagesChange,
        )
    }
}
