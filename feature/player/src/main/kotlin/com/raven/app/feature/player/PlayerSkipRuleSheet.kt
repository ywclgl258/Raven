package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSliderRow
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import kotlin.math.roundToInt

@Composable
internal fun PlayerIntroSkipOptions(
    currentPositionMsProvider: () -> Long,
    introStartSecState: MutableIntState,
    introEndSecState: MutableIntState,
) {
    var introEndSec by introEndSecState
    var introStartSec by introStartSecState
    RavenGroupedSection(title = "片头跳过区间") {
        RavenGroupedSliderRow(
            title = "片头开始",
            value = introStartSec.toFloat(),
            onValueChange = { raw ->
                val next = ((raw / 5f).roundToInt() * 5).coerceIn(0, 180)
                introStartSec = next
                if (introEndSec in 1..next) introEndSec = (next + 5).coerceAtMost(300)
            },
            valueLabel = "${introStartSec} 秒",
            icon = RavenIcons.Outlined.SkipNext,
            valueRange = 0f..180f,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedSliderRow(
            title = "片头结束（0 秒即禁用）",
            value = introEndSec.toFloat(),
            onValueChange = { raw ->
                val next = ((raw / 5f).roundToInt() * 5).coerceIn(0, 300)
                introEndSec = if (next > 0 && next <= introStartSec) (introStartSec + 5).coerceAtMost(300) else next
            },
            valueLabel = if (introEndSec > 0) "${introEndSec} 秒" else "关闭",
            icon = RavenIcons.Outlined.SkipNext,
            valueRange = 0f..300f,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "以当前进度设为片头结束",
            value = RavenFormatters.formatDurationMs(currentPositionMsProvider()),
            icon = RavenIcons.Filled.PlayArrow,
            onClick = {
                val sec = (currentPositionMsProvider() / 1_000L).toInt().coerceIn(5, 300)
                if (sec <= introStartSec) introStartSec = 0
                introEndSec = sec
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSkipRuleSheet(
    uiState: PlayerUiState,
    currentPositionMsProvider: () -> Long,
    onDismiss: () -> Unit,
    onSave: (introStartSeconds: Int, introEndSeconds: Int, outroDurationSeconds: Int, autoSkip: Boolean) -> Unit,
    onClear: () -> Unit,
) {
    val existing = uiState.activeSkipRule
    val introStartSecState = remember(existing) { mutableIntStateOf(skipSeconds(existing?.introStartMs)) }
    var introStartSec by introStartSecState
    val introEndSecState = remember(existing) {
        mutableIntStateOf(skipSeconds(existing?.introEndMs))
    }
    var introEndSec by introEndSecState
    var outroSec by remember(existing) {
        mutableIntStateOf(skipSeconds(existing?.outroStartMs))
    }
    var autoSkip by remember(existing) {
        mutableStateOf(existing?.autoSkip ?: false)
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "片头 / 片尾跳过规则",
        subtitle = "纯本地离线保存，按同系列标题自动复用，绝不上传任何播放记录",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PlayerIntroSkipOptions(currentPositionMsProvider, introStartSecState, introEndSecState)

            RavenGroupedSection(title = "片尾跳过与行为") {
                RavenGroupedSliderRow(
                    title = "片尾提前提示时长",
                    subtitle = "距离视频结束还剩该秒数时浮现「跳过片尾」胶囊",
                    value = outroSec.toFloat(),
                    onValueChange = { raw ->
                        outroSec = ((raw / 5f).roundToInt() * 5).coerceIn(0, 300)
                    },
                    valueLabel = if (outroSec > 0) "末尾 ${outroSec} 秒" else "关闭",
                    icon = RavenIcons.Outlined.SkipNext,
                    valueRange = 0f..300f,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedSwitchRow(
                    title = "命中片头时自动跳过",
                    subtitle = "关闭时在右下角浮现毛玻璃「跳过片头」胶囊供手动点按",
                    checked = autoSkip,
                    onCheckedChange = { autoSkip = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (existing != null) {
                    RavenSecondaryButton(
                        text = "清除规则",
                        onClick = onClear,
                        modifier = Modifier.weight(1f),
                        variant = RavenSecondaryButtonVariant.Surface2,
                    )
                }
                RavenPrimaryButton(
                    text = "保存本地规则",
                    onClick = { onSave(introStartSec, introEndSec, outroSec, autoSkip) },
                    modifier = Modifier.weight(1f),
                    variant = RavenPrimaryButtonVariant.Cta,
                    contentPadding = PaddingValues(vertical = 13.dp),
                )
            }
        }
    }
}

private fun skipSeconds(milliseconds: Long?): Int = ((milliseconds ?: 0L) / 1_000L).toInt().coerceIn(0, 300)
