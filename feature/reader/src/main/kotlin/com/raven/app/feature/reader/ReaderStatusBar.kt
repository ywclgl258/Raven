package com.raven.app.feature.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
internal fun ReaderScrollStatus(
    autoPageIntervalSeconds: Int,
    smoothStripScroll: Boolean,
    autoScrollSpeedDp: Int,
) {
    val colors = LocalRavenColors.current
    if (smoothStripScroll && autoScrollSpeedDp > 0) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.AutoMode,
                contentDescription = "平滑连续滚动中",
                tint = colors.crimson,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = "${autoScrollSpeedDp}dp/s",
                style = RavenTabularTextStyle.copy(fontSize = 11.sp),
                color = colors.crimson,
            )
        }
    } else if (autoPageIntervalSeconds > 0) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.AutoMode,
                contentDescription = "自动翻页中",
                tint = colors.crimson,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = "${autoPageIntervalSeconds}s",
                style = RavenTabularTextStyle.copy(fontSize = 11.sp),
                color = colors.crimson,
            )
        }
    }
}

@Composable
internal fun ReaderStatusContent(
    currentPage: Int,
    totalPages: Int,
    progressPercent: Int,
    autoPageIntervalSeconds: Int,
    modifier: Modifier,
    widePageHalf: WidePageHalf,
    smoothStripScroll: Boolean,
    autoScrollSpeedDp: Int,
    clockText: String,
    batteryPercent: Int,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(RavenShapes.PillShape)
            .background(colors.badgeBackdrop)
            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag(ReaderTestTags.READER_STATUS_BAR),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val halfLabel = when (widePageHalf) {
            WidePageHalf.FIRST_HALF -> " · 左/前"
            WidePageHalf.SECOND_HALF -> " · 右/后"
            WidePageHalf.FULL -> ""
        }
        Text(
            text = RavenFormatters.formatPageProgress(currentPage, totalPages) + halfLabel,
            style = RavenTabularTextStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = colors.inkPrimary,
        )
        Text(
            text = "$progressPercent%",
            style = RavenTabularTextStyle.copy(fontSize = 11.sp),
            color = colors.inkSecondary,
        )
        ReaderScrollStatus(autoPageIntervalSeconds, smoothStripScroll, autoScrollSpeedDp)
        Text(
            text = clockText,
            style = RavenTabularTextStyle.copy(fontSize = 11.sp),
            color = colors.inkSecondary,
        )
        if (batteryPercent >= 0) {
            Text(
                text = "$batteryPercent%",
                style = RavenTabularTextStyle.copy(fontSize = 11.sp),
                color = if (batteryPercent <= 15) colors.warning else colors.inkSecondary,
            )
        }
    }
}

/**
 * Compact corner status HUD rendered when immersive reader chrome is hidden (`!chromeVisible`).
 * Shows live local clock (`HH:mm`), battery percentage, tabular `page / total`, progress %,
 * and an optional active auto-page badge.
 */
@Composable
internal fun ReaderStatusBar(
    currentPage: Int,
    totalPages: Int,
    progressPercent: Int,
    autoPageIntervalSeconds: Int,
    modifier: Modifier = Modifier,
    widePageHalf: WidePageHalf = WidePageHalf.FULL,
    smoothStripScroll: Boolean = false,
    autoScrollSpeedDp: Int = 0,
) {
    val colors = LocalRavenColors.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var clockText by remember { mutableStateOf(formatCurrentTimeHm()) }
    var batteryPercent by remember { mutableIntStateOf(readBatteryPercent(context)) }

    // Update wall-clock time only while STARTED (zero background battery drain).
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                clockText = formatCurrentTimeHm()
                val nowMs = System.currentTimeMillis()
                val delayToNextMinute = (60_000L - (nowMs % 60_000L)).coerceIn(1_000L, 60_000L)
                delay(delayToNextMinute)
            }
        }
    }

    // Observe battery percentage cleanly via ACTION_BATTERY_CHANGED sticky broadcast.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent != null) {
                    val pct = extractBatteryPercent(intent)
                    if (pct >= 0) batteryPercent = pct
                }
            }
        }
        val sticky = runCatching {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        sticky?.let {
            val pct = extractBatteryPercent(it)
            if (pct >= 0) batteryPercent = pct
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    ReaderStatusContent(
        currentPage, totalPages, progressPercent, autoPageIntervalSeconds, modifier,
        widePageHalf, smoothStripScroll, autoScrollSpeedDp, clockText, batteryPercent,
    )
}

private fun formatCurrentTimeHm(): String {
    val formatter = SimpleDateFormat("HH:mm", Locale.ROOT)
    return formatter.format(Date())
}

private fun readBatteryPercent(context: Context): Int = runCatching {
    val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    sticky?.let(::extractBatteryPercent) ?: -1
}.getOrDefault(-1)

private fun extractBatteryPercent(intent: Intent): Int {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return -1
    return ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
}
