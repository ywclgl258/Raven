package com.raven.app.feature.reader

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
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ImageUpscaleMode

/** Shared warning shown wherever AI upscaling can be enabled. */
internal const val UPSCALE_PERFORMANCE_WARNING: String =
    "AI 超分会持续占用 GPU 与电量，阅读时可能出现滑动卡顿；已下载作品建议在「下载中心 → 超分处理」离线预处理。"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderUpscalePreferenceRow(
    selectedMode: ImageUpscaleMode,
    onSelectMode: (ImageUpscaleMode) -> Unit,
    modifier: Modifier = Modifier,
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
                Text("Rust 原生重采样与边缘锐化，对长边与像素做防 OOM 上限保护", style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ImageUpscaleMode.entries.forEach { mode ->
                RavenFilterChip(
                    label = mode.label,
                    selected = selectedMode == mode,
                    onClick = { onSelectMode(mode) },
                    modifier = Modifier.testTag("reader_upscale_${mode.factor}"),
                )
            }
        }
        if (selectedMode.isEnabled) {
            RavenInlineBanner(
                message = UPSCALE_PERFORMANCE_WARNING,
                tone = RavenStatusTone.WARNING,
                modifier = Modifier.testTag("reader_upscale_warning"),
            )
        }
    }
}
