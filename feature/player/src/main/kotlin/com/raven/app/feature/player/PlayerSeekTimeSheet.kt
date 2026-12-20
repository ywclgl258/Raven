package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenAnimatedLabel
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextField
import com.raven.app.core.designsystem.component.RavenTextFieldOptions
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle

internal fun seekTimeMillis(hours: String, minutes: String, seconds: String, durationMs: Long): Long? {
    val values = listOf(hours, minutes, seconds)
    if (values.all { it.isEmpty() }) return null
    val (h, m, s) = values.map { it.ifEmpty { "0" }.toIntOrNull() ?: return null }
    if (h < 0 || m !in 0..59 || s !in 0..59) return null
    return ((h * 3600L + m * 60L + s) * 1000L).takeIf { it in 0 until durationMs }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerSeekTimeSheet(positionMs: Long, durationMs: Long, onDismiss: () -> Unit, onSeek: (Long) -> Unit) {
    var hours by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableStateOf("") }
    var seconds by rememberSaveable { mutableStateOf("") }
    val target = seekTimeMillis(hours, minutes, seconds, durationMs)
    val empty = hours.isEmpty() && minutes.isEmpty() && seconds.isEmpty()
    val submit = { if (target != null) onSeek(target) }
    val duration = RavenFormatters.formatDurationMs(durationMs)
    val hint = when {
        empty -> "空白按 0 计算"
        target == null -> "分、秒应小于 60，目标时间需早于 $duration"
        else -> "跳转到 ${RavenFormatters.formatDurationMs(target)}"
    }
    RavenBottomSheet(
        title = "跳转时间",
        subtitle = "${RavenFormatters.formatDurationMs(positionMs)} / $duration",
        onDismissRequest = onDismiss,
        trailingAction = { RavenTextButton("取消", onClick = onDismiss) },
        modifier = Modifier.testTag("player_seek_time_sheet"),
    ) {
        RavenSheetContentColumn {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val field = Modifier.weight(1f)
                if (durationMs > 3_600_000) TimeField(hours, "时", "hours", field, { hours = it })
                TimeField(minutes, "分", "minutes", field, { minutes = it })
                TimeField(seconds, "秒", "seconds", field, { seconds = it }, submit)
            }
            val colors = LocalRavenColors.current
            RavenAnimatedLabel(hint) {
                Text(it, color = if (!empty && target == null) colors.error else colors.inkSecondary)
            }
            RavenPrimaryButton(
                text = "跳转", enabled = target != null, onClick = submit,
                modifier = Modifier.fillMaxWidth().testTag("player_seek_confirm"),
                variant = RavenPrimaryButtonVariant.Cta,
            )
        }
    }
}

@Composable
private fun TimeField(
    value: String,
    label: String,
    unit: String,
    modifier: Modifier,
    onChange: (String) -> Unit,
    onDone: (() -> Unit)? = null,
) {
    RavenTextField(
        value = value,
        onValueChange = { raw -> if (raw.length <= 3 && raw.all { it in '0'..'9' }) onChange(raw) },
        modifier = modifier.testTag("player_seek_$unit"),
        options = RavenTextFieldOptions(
            label = { Text(label) },
            placeholder = { Text("00") },
            singleLine = true,
            textStyle = RavenTabularMediumTextStyle,
            isError = unit != "hours" && (value.toIntOrNull() ?: 0) > 59,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        ),
    )
}
