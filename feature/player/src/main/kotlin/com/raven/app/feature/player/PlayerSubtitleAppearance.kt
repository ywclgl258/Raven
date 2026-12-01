package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.icon.RavenIcons
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun PlayerSubtitleOffsetControls(
    externalLoaded: Boolean,
    externalSelected: Boolean,
    offsetMs: Int,
    onOffsetChanged: (Float) -> Unit,
    onAdjustOffsetMs: (Int) -> Unit,
) {
    if (externalLoaded) {
        RavenGroupedDivider()
        RavenGroupedSliderRow(
            title = "本地字幕同步偏移",
            subtitle = "正值延后，负值提前",
            value = offsetMs / 1_000f,
            onValueChange = onOffsetChanged,
            valueLabel = String.format(Locale.ROOT, "%+.2f 秒", offsetMs / 1_000f),
            valueRange = -10f..10f,
            steps = 99,
            enabled = externalSelected,
        )
        if (externalSelected) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenFilterChip(
                    label = "-50ms",
                    selected = false,
                    onClick = { onAdjustOffsetMs(-50) },
                )
                RavenFilterChip(
                    label = "+50ms",
                    selected = false,
                    onClick = { onAdjustOffsetMs(50) },
                )
            }
        }
        RavenGroupedDivider()
        RavenGroupedRow(
            title = "重置同步偏移",
            enabled = offsetMs != 0,
            onClick = { onOffsetChanged(0f) },
        )
    }
}

@Composable
internal fun PlayerSubtitleAppearanceControls(
    externalLoaded: Boolean,
    externalSelected: Boolean,
    appearance: PlayerSubtitleAppearance,
    offsetMs: Int,
    onAppearanceChanged: (PlayerSubtitleAppearance) -> Unit,
    onOffsetChanged: (Float) -> Unit,
    onAdjustOffsetMs: (Int) -> Unit,
    onRemoveExternalSubtitle: () -> Unit,
) {
    RavenGroupedSection(title = "字幕显示") {
        RavenGroupedSliderRow(
            title = "字幕字号",
            value = appearance.sizePercent.toFloat(),
            onValueChange = { onAppearanceChanged(appearance.copy(sizePercent = it.roundToInt())) },
            valueLabel = "${appearance.sizePercent}%",
            valueRange = 50f..200f,
            steps = 14,
        )
        RavenGroupedDivider()
        RavenGroupedSliderRow(
            title = "字幕底部边距",
            value = appearance.bottomPercent.toFloat(),
            onValueChange = { onAppearanceChanged(appearance.copy(bottomPercent = it.roundToInt())) },
            valueLabel = "${appearance.bottomPercent}%",
            valueRange = 0f..30f,
            steps = 29,
        )
        RavenGroupedDivider()
        val strokePercent = (appearance.strokeAlpha.coerceIn(0f, 1f) * 100f).roundToInt()
        RavenGroupedSliderRow(
            title = "字幕背景与描边透明度",
            value = strokePercent.toFloat(),
            onValueChange = { raw ->
                val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(0, 100)
                onAppearanceChanged(appearance.copy(strokeAlpha = snapped / 100f))
            },
            valueLabel = "$strokePercent%",
            valueRange = 0f..100f,
            steps = 19,
        )
        PlayerSubtitleOffsetControls(
            externalLoaded, externalSelected, offsetMs, onOffsetChanged, onAdjustOffsetMs,
        )
    }
    if (externalLoaded) {
        RavenGroupedSection {
            RavenGroupedRow(
                title = "移除本地字幕",
                icon = RavenIcons.Outlined.DeleteOutline,
                destructive = true,
                onClick = onRemoveExternalSubtitle,
            )
        }
    }
}
