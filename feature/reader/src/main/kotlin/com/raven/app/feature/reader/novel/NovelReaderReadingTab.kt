package com.raven.app.feature.reader.novel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun NovelReadingTab(
    typography: NovelTypographySettings,
    pageAnimation: NovelPageAnimation,
    onSelectPageAnimation: (NovelPageAnimation) -> Unit,
    onUpdateTypography: ((NovelTypographySettings) -> NovelTypographySettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RavenGroupedSection(title = "翻页方式") {
            RavenSegmentedTabs(
                items = NovelReadingDirection.entries,
                selectedItem = typography.readingDirection,
                labelProvider = { it.label },
                onItemSelected = { dir -> onUpdateTypography { it.copy(readingDirection = dir) } },
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
            RavenGroupedDivider()
            RavenSegmentedTabs(
                items = NovelPageAnimation.entries,
                selectedItem = pageAnimation,
                labelProvider = { it.label },
                onItemSelected = onSelectPageAnimation,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            )
        }
        RavenGroupedSection(title = "阅读辅助") {
            RavenGroupedSwitchRow(
                title = "保持屏幕常亮",
                checked = typography.keepScreenOn,
                onCheckedChange = { v -> onUpdateTypography { it.copy(keepScreenOn = v) } },
            )
            RavenGroupedDivider()
            RavenGroupedSwitchRow(
                title = "底部状态栏",
                subtitle = "隐藏菜单时显示时间、电量与进度",
                checked = typography.showStatusBar,
                onCheckedChange = { v -> onUpdateTypography { it.copy(showStatusBar = v) } },
            )
            RavenGroupedDivider()
            RavenGroupedSwitchRow(
                title = "音量键翻页",
                checked = typography.volumeKeyPageTurn,
                onCheckedChange = { v -> onUpdateTypography { it.copy(volumeKeyPageTurn = v) } },
            )
            RavenGroupedDivider()
            RavenGroupedSliderRow(
                title = "阅读亮度",
                subtitle = "0 为跟随系统亮度",
                value = typography.brightnessPercent.toFloat(),
                onValueChange = { v -> onUpdateTypography { it.copy(brightnessPercent = v.roundToInt()) } },
                valueLabel = if (typography.brightnessPercent <= 0) "跟随系统" else "${typography.brightnessPercent}%",
                valueRange = NovelTypographySettings.MIN_BRIGHTNESS_PERCENT.toFloat()..NovelTypographySettings.MAX_BRIGHTNESS_PERCENT.toFloat(),
                steps = 20,
            )
            RavenGroupedDivider()
            RavenGroupedSliderRow(
                title = "自动滚屏速度",
                subtitle = "0 为关闭；正文操作时自动暂停",
                value = typography.autoScrollSpeedDp.toFloat(),
                onValueChange = { v -> onUpdateTypography { it.copy(autoScrollSpeedDp = (v / 10f).roundToInt() * 10) } },
                valueLabel = if (typography.autoScrollSpeedDp <= 0) "关闭" else "${typography.autoScrollSpeedDp} dp/s",
                valueRange = 0f..NovelTypographySettings.MAX_AUTO_SCROLL_SPEED_DP.toFloat(),
                steps = 10,
            )
            RavenGroupedDivider()
            RavenGroupedSliderRow(
                title = "听书语速",
                value = typography.ttsSpeechRate,
                onValueChange = { v -> onUpdateTypography { it.copy(ttsSpeechRate = (v * 10f).roundToInt() / 10f) } },
                valueLabel = String.format(Locale.ROOT, "%.1fx", typography.ttsSpeechRate),
                valueRange = NovelTypographySettings.MIN_TTS_SPEECH_RATE..NovelTypographySettings.MAX_TTS_SPEECH_RATE,
                steps = 13,
            )
        }
        NovelTtsVoiceSection(selectedVoiceName = typography.ttsVoiceName, onVoiceSelected = { name ->
            onUpdateTypography { it.copy(ttsVoiceName = name) }
        })
    }
}
