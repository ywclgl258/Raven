package com.raven.app.feature.settings

import com.raven.app.core.common.formatSpeedValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Shared pure-Kotlin display formatters for `:feature:settings`.
 */
internal object SettingsFormatters {
    val QUALITY_OPTIONS: List<Pair<String, String>> = listOf(
        "auto" to "自动（按网络状况自适应）",
        "1080p" to "1080p 全高清",
        "720p" to "720p 高清",
        "480p" to "480p 流畅省流",
    )

    fun qualityLabel(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "auto", "" -> "自动"
        "1080p" -> "1080p"
        "720p" -> "720p"
        "480p" -> "480p"
        else -> raw
    }

    fun formatSpeed(speed: Float): String =
        formatSpeedValue(snapPlaybackSpeed(speed), minFractionDigits = 2, maxFractionDigits = 2)

    /** Snaps playback speed onto clean 0.25× steps within `[0.25, 3.0]`. */
    fun snapPlaybackSpeed(speed: Float): Float {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        return (clamped * 4f).roundToInt() / 4f
    }

    fun formatTimestamp(epochMs: Long): String {
        if (epochMs <= 0L) return "未知时间"
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return formatter.format(Date(epochMs))
    }
}
