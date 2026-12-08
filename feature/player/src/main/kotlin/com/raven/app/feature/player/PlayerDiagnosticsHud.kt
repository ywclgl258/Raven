package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.media.playback.PlayerPlaybackDiagnostics
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Refresh cadence for the floating decode-stats HUD while it is visible. */
internal const val PLAYER_DIAGNOSTICS_REFRESH_MS: Long = 1_000L

/**
 * Floating decode statistics panel (resolution / frame rate / codec MIME / dropped frames /
 * bandwidth estimate / buffered duration). Visible only when the playback settings switch is on;
 * sampled from ExoPlayer about once per second while shown.
 */
@Composable
internal fun PlayerDiagnosticsHud(
    viewModel: PlayerViewModel,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    var snapshot by remember { mutableStateOf<PlayerPlaybackDiagnostics?>(null) }
    LaunchedEffect(viewModel) {
        while (isActive) {
            snapshot = viewModel.playbackExtras.playbackDiagnostics()
            delay(PLAYER_DIAGNOSTICS_REFRESH_MS)
        }
    }
    val stats = snapshot ?: return
    val colors = LocalRavenColors.current
    RavenFrostedBox(
        reduceTransparency = LocalReduceTransparency.current,
        borderColor = colors.rimHighlight,
        modifier = modifier.widthIn(max = 220.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("解码统计", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
            DiagnosticsRow("分辨率", if (stats.width > 0 && stats.height > 0) "${stats.width}×${stats.height}" else "—")
            DiagnosticsRow("帧率", formatDiagnosticsFrameRate(stats.frameRate))
            DiagnosticsRow("编码", stats.mimeType ?: "—")
            DiagnosticsRow("丢帧", stats.droppedFrames.toString())
            DiagnosticsRow("带宽", formatDiagnosticsBandwidth(stats.bandwidthKbps))
            DiagnosticsRow("缓冲", String.format(Locale.US, "%.1f s", stats.bufferedMs / 1000f))
        }
    }
}

@Composable
private fun DiagnosticsRow(label: String, value: String) {
    val colors = LocalRavenColors.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
        Text(value, style = RavenTabularTextStyle, color = colors.inkPrimary, maxLines = 1)
    }
}

private fun formatDiagnosticsFrameRate(frameRate: Float): String =
    if (frameRate > 0f && frameRate.isFinite()) String.format(Locale.US, "%.2f fps", frameRate) else "—"

private fun formatDiagnosticsBandwidth(kbps: Int): String = when {
    kbps <= 0 -> "—"
    kbps >= 1_000 -> String.format(Locale.US, "%.1f Mbps", kbps / 1_000f)
    else -> "$kbps kbps"
}
