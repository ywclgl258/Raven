package com.raven.app.feature.reader.novel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NovelBottomStatusBar(
    chapterTitle: String,
    percent: Int,
    pagedLabel: String?,
    palette: NovelReaderPalette,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val formatter = remember { SimpleDateFormat("HH:mm", Locale.ROOT) }
    var clock by remember { mutableStateOf(formatter.format(Date())) }
    var battery by remember { mutableIntStateOf(readDeviceBattery(context)) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                clock = formatter.format(Date())
                delay(resolveNovelClockMinuteDelayMs(System.currentTimeMillis()))
            }
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val lvl = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (lvl >= 0 && scale > 0) battery = ((lvl * 100f) / scale).roundToInt()
            }
        }
        runCatching { context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    val safeBottomInsets = WindowInsets.navigationBarsIgnoringVisibility
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    Row(
        modifier = modifier.fillMaxWidth().windowInsetsPadding(safeBottomInsets).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(chapterTitle, style = MaterialTheme.typography.labelSmall, color = palette.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(pagedLabel ?: "$percent%", style = MaterialTheme.typography.labelSmall.tabular(), color = palette.inkSecondary)
        Text(clock, style = MaterialTheme.typography.labelSmall.tabular(), color = palette.inkSecondary)
        if (battery >= 0) Text("$battery%", style = MaterialTheme.typography.labelSmall.tabular(), color = palette.inkSecondary)
    }
}

@Composable
internal fun NovelTtsFloatingBar(
    ttsState: NovelTtsState,
    onPrevParagraph: () -> Unit,
    onTogglePlay: () -> Unit,
    onNextParagraph: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clip(RavenShapes.PillShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "听书 ${ttsState.currentPosition + 1}/${ttsState.totalParagraphs.coerceAtLeast(1)}",
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = colors.inkPrimary,
            modifier = Modifier.padding(start = 6.dp, end = 4.dp),
        )
        RavenIconButton(icon = RavenIcons.Outlined.SkipPrevious, contentDescription = "上一段", onClick = onPrevParagraph)
        RavenIconButton(
            icon = if (ttsState.isPlaying) RavenIcons.Outlined.Pause else RavenIcons.Outlined.PlayArrow,
            contentDescription = if (ttsState.isPlaying) "暂停朗读" else "继续朗读",
            onClick = onTogglePlay,
        )
        RavenIconButton(icon = RavenIcons.Outlined.SkipNext, contentDescription = "下一段", onClick = onNextParagraph)
        RavenIconButton(icon = RavenIcons.Outlined.Close, contentDescription = "停止听书", onClick = onStop)
    }
}

internal fun resolveNovelClockMinuteDelayMs(nowMs: Long): Long =
    (60_000L - (nowMs % 60_000L)).coerceIn(250L, 60_000L)

private fun readDeviceBattery(context: Context): Int = runCatching {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return -1
    val lvl = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (lvl >= 0 && scale > 0) ((lvl * 100f) / scale).roundToInt() else -1
}.getOrDefault(-1)
