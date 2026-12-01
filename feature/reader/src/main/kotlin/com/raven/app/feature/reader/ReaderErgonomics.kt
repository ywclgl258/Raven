package com.raven.app.feature.reader

import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.reader.ReaderBuffer

enum class TapZonePreset(
    val storageKey: String,
    val label: String,
    val description: String,
) {
    CLASSIC("CLASSIC", "经典三区", "左 28% 上一页 · 中间菜单 · 右 28% 下一页"),
    L_SHAPE("L_SHAPE", "单手 L 型", "右侧与底部均翻下一页 · 左上上一页 · 中央菜单"),
    EDGE("EDGE", "左右边缘", "仅最外侧 18% 翻页，更大中央控制区"),
    OFF("OFF", "关闭点击翻页", "全屏轻点均切换控制栏"),
    ;

    companion object {
        fun fromKey(raw: String): TapZonePreset =
            entries.firstOrNull { it.storageKey.equals(raw.trim(), ignoreCase = true) } ?: CLASSIC
    }
}

data class TapZoneConfig(
    val preset: TapZonePreset = TapZonePreset.CLASSIC,
    val reversed: Boolean = false,
) {
    fun encode(): String = when {
        preset == TapZonePreset.OFF -> TapZonePreset.OFF.storageKey
        reversed -> "${preset.storageKey}$REVERSED_SUFFIX"
        else -> preset.storageKey
    }

    companion object {
        private const val REVERSED_SUFFIX = ":REVERSED"

        fun parse(raw: String?, tapZonesEnabled: Boolean = true): TapZoneConfig {
            if (!tapZonesEnabled) return TapZoneConfig(TapZonePreset.OFF, reversed = false)
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return TapZoneConfig(TapZonePreset.CLASSIC, reversed = false)
            val reversed = trimmed.endsWith(REVERSED_SUFFIX, ignoreCase = true)
            val baseKey = if (reversed) trimmed.dropLast(REVERSED_SUFFIX.length) else trimmed
            val preset = TapZonePreset.fromKey(baseKey)
            return TapZoneConfig(
                preset = preset,
                reversed = reversed && preset != TapZonePreset.OFF,
            )
        }
    }
}

enum class TapZoneAction {
    PREVIOUS,
    NEXT,
    TOGGLE_CHROME,
}

/**
 * Pure hit-test mapping normalized `(xFraction, yFraction)` in `0f..1f` to [TapZoneAction].
 *
 * - `CLASSIC`: left 28% / right 28% turn pages, center 44% toggles chrome (respects RTL + reverse).
 * - `L_SHAPE`: right 28% AND bottom 28% advance to next page for one-handed thumb use; top-left
 *   28% goes back; remaining upper-center toggles chrome (respects reverse).
 * - `EDGE`: outer 18% left/right edges turn pages, wide 64% center toggles chrome.
 * - `OFF`: every tap toggles chrome.
 */
internal fun resolveTapZoneAction(
    xFraction: Float,
    yFraction: Float,
    config: TapZoneConfig,
    isRtl: Boolean = false,
): TapZoneAction {
    if (!xFraction.isFinite() || !yFraction.isFinite()) return TapZoneAction.TOGGLE_CHROME
    val x = xFraction.coerceIn(0f, 1f)
    val y = yFraction.coerceIn(0f, 1f)
    val raw = when (config.preset) {
        TapZonePreset.OFF -> TapZoneAction.TOGGLE_CHROME
        TapZonePreset.CLASSIC -> when {
            x < 0.28f -> if (isRtl) TapZoneAction.NEXT else TapZoneAction.PREVIOUS
            x > 0.72f -> if (isRtl) TapZoneAction.PREVIOUS else TapZoneAction.NEXT
            else -> TapZoneAction.TOGGLE_CHROME
        }
        TapZonePreset.EDGE -> when {
            x < 0.18f -> if (isRtl) TapZoneAction.NEXT else TapZoneAction.PREVIOUS
            x > 0.82f -> if (isRtl) TapZoneAction.PREVIOUS else TapZoneAction.NEXT
            else -> TapZoneAction.TOGGLE_CHROME
        }
        TapZonePreset.L_SHAPE -> when {
            y > 0.72f -> TapZoneAction.NEXT
            x > 0.72f -> TapZoneAction.NEXT
            x < 0.28f -> TapZoneAction.PREVIOUS
            else -> TapZoneAction.TOGGLE_CHROME
        }
    }
    if (!config.reversed) return raw
    return when (raw) {
        TapZoneAction.NEXT -> TapZoneAction.PREVIOUS
        TapZoneAction.PREVIOUS -> TapZoneAction.NEXT
        TapZoneAction.TOGGLE_CHROME -> TapZoneAction.TOGGLE_CHROME
    }
}

internal val STRIP_PAGE_GAP_PRESETS_DP: List<Int> = listOf(0, 4, 12)

internal fun stripPageGapLabel(gapDp: Int): String = when (gapDp) {
    0 -> "无缝 0dp"
    4 -> "紧凑 4dp"
    12 -> "画廊 12dp"
    else -> "${gapDp}dp"
}

/** Adaptive memory budget bounds exposed in reader settings (32–96 MiB). */
internal const val READER_MEMORY_BUDGET_MIN_MB: Int = 32

internal const val READER_MEMORY_BUDGET_MAX_MB: Int = 96

/**
 * Resolves the effective offscreen decode budget in bytes.
 * When the persisted value is still the legacy 24 MiB default, adopts the device-adaptive
 * [recommendedBytes] (32–96 MiB from [ReaderBuffer.recommendedOffscreenBudgetBytes]); explicit
 * user choices in `32..96 MiB` are honoured directly.
 */
internal fun resolveEffectiveOffscreenBudgetBytes(
    configuredMb: Int,
    recommendedBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES,
): Long {
    val recommendedMb = (recommendedBytes / (1024L * 1024L)).toInt()
        .coerceIn(READER_MEMORY_BUDGET_MIN_MB, READER_MEMORY_BUDGET_MAX_MB)
    val effectiveMb = if (configuredMb <= AppSettings.DEFAULT_READER_MEMORY_BUDGET_MB) {
        recommendedMb
    } else {
        configuredMb.coerceIn(READER_MEMORY_BUDGET_MIN_MB, READER_MEMORY_BUDGET_MAX_MB)
    }
    return effectiveMb.toLong() * 1024L * 1024L
}
