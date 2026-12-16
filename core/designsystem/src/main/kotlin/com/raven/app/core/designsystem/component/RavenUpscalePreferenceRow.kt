package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ImageUpscaleMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RavenUpscalePreferenceRow(
    selectedMode: ImageUpscaleMode,
    onSelectMode: (ImageUpscaleMode) -> Unit,
    modifier: Modifier = Modifier,
    tagPrefix: String = "reader_upscale",
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(
                imageVector = RavenIcons.Outlined.HighQuality,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("图片超分增强（全局）", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
                Text(
                    "QuickSRNet 默认关闭。请先在阅读设置中下载引擎和模型。滑动时持续增强当前页和邻页，大图会限制输出尺寸。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ImageUpscaleMode.entries.forEach { mode ->
                RavenFilterChip(
                    label = mode.label,
                    selected = selectedMode == mode,
                    onClick = { onSelectMode(mode) },
                    modifier = Modifier.testTag("${tagPrefix}_${mode.factor}"),
                )
            }
        }
        RavenUpscaleWarning(selectedMode, Modifier.testTag("${tagPrefix}_warning"))
    }
}

@Composable
fun RavenUpscaleWarning(mode: ImageUpscaleMode, modifier: Modifier = Modifier) {
    if (!mode.isEnabled) return
    RavenInlineBanner(
        message = mode.performanceWarning,
        tone = RavenStatusTone.WARNING,
        modifier = modifier,
        messageMaxLines = 5,
    )
}
