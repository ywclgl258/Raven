package com.raven.app.feature.reader

import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.model.ReaderPreferences

/**
 * Pure-Kotlin reader ergonomics contracts:
 * - 4 tap-zone presets (`CLASSIC`, `L_SHAPE`, `EDGE`, `OFF`) with optional direction reversal
 * - Strip page gap presets (`0dp` seamless / `4dp` compact / `12dp` gallery)
 * - Virtual logical-page sequence for `autoSplitWidePages` across swipe, tap, volume key, and auto-page
 * - Adaptive offscreen memory budget resolution aligned with [ReaderBuffer.recommendedOffscreenBudgetBytes]
 * - Foldable Book Posture hinge-avoidance split geometry
 */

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

/** Half-page slice for `autoSplitWidePages` virtual logical pages in LTR/RTL paged modes. */
enum class WidePageHalf {
    FULL,
    FIRST_HALF,
    SECOND_HALF,
}

/**
 * Virtual logical page consumed uniformly by swipe (`HorizontalPager`), tap zones, volume keys,
 * keyboard arrows, and auto-page loop when `autoSplitWidePages` is active.
 */
data class LogicalReaderPage(
    val pageNumber: Int,
    val half: WidePageHalf = WidePageHalf.FULL,
) {
    val key: String
        get() = when (half) {
            WidePageHalf.FULL -> "$pageNumber"
            WidePageHalf.FIRST_HALF -> "${pageNumber}_h0"
            WidePageHalf.SECOND_HALF -> "${pageNumber}_h1"
        }

    fun badgeLabel(): String? = when (half) {
        WidePageHalf.FULL -> null
        WidePageHalf.FIRST_HALF -> "1/2"
        WidePageHalf.SECOND_HALF -> "2/2"
    }
}

internal fun buildLogicalPages(
    pageNumbers: List<Int>,
    pageAspectRatios: Map<Int, Float>,
    autoSplitWidePages: Boolean,
): List<LogicalReaderPage> {
    if (pageNumbers.isEmpty()) return emptyList()
    if (!autoSplitWidePages) {
        return pageNumbers.map { LogicalReaderPage(it, WidePageHalf.FULL) }
    }
    return buildList(pageNumbers.size + 4) {
        for (page in pageNumbers) {
            val ratio = pageAspectRatios[page]
            if (ratio != null && ratio > WIDE_PAGE_ASPECT_RATIO) {
                add(LogicalReaderPage(page, WidePageHalf.FIRST_HALF))
                add(LogicalReaderPage(page, WidePageHalf.SECOND_HALF))
            } else {
                add(LogicalReaderPage(page, WidePageHalf.FULL))
            }
        }
    }
}

internal fun findLogicalPageIndex(
    logicalPages: List<LogicalReaderPage>,
    pageNumber: Int,
    preferredHalf: WidePageHalf,
): Int {
    if (logicalPages.isEmpty()) return 0
    val exact = logicalPages.indexOfFirst { it.pageNumber == pageNumber && it.half == preferredHalf }
    if (exact >= 0) return exact
    val byPage = logicalPages.indexOfFirst { it.pageNumber == pageNumber }
    return if (byPage >= 0) byPage else 0
}

internal fun adjacentLogicalPage(
    logicalPages: List<LogicalReaderPage>,
    currentPage: Int,
    currentHalf: WidePageHalf,
    forward: Boolean,
): LogicalReaderPage? {
    if (logicalPages.isEmpty()) return null
    val idx = findLogicalPageIndex(logicalPages, currentPage, currentHalf)
    val nextIdx = idx + if (forward) 1 else -1
    return logicalPages.getOrNull(nextIdx)
}

/**
 * Pure alignment decision for `SpreadReaderViewport` when `sheets` reorders mid-reading
 * (e.g. after a preceding wide page finishes decoding). Returns the target sheet index to
 * scroll to under the realignment lock, or `null` if the pager is already aligned.
 */
internal fun resolveSpreadRealignmentTarget(
    sheets: List<List<Int>>,
    currentPage: Int,
    pagerIndex: Int,
    isUserScrolling: Boolean,
): Int? {
    if (sheets.isEmpty() || isUserScrolling) return null
    val targetIdx = sheets.indexOfFirst { currentPage in it }.coerceIn(0, sheets.lastIndex)
    return targetIdx.takeIf { it != pagerIndex }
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

/**
 * Effective shift-by-one flag uniting the persisted Wave 1 `spreadPageShift` column with
 * legacy `spreadPageOffset`.
 */
internal fun ReaderPreferences.isSpreadShiftedByOne(): Boolean =
    spreadPageShift != 0 || spreadPageOffset > 0

/**
 * Pixel-exact pane widths for a foldable Book Posture vertical separating hinge.
 */
internal data class BookPostureSplit(
    val leftPaneWidthDp: Dp,
    val hingeWidthDp: Dp,
    val rightPaneWidthDp: Dp,
)

internal fun computeBookPostureSplit(
    viewportWidthDp: Float,
    hingeLeftDp: Float,
    hingeRightDp: Float,
): BookPostureSplit? {
    if (!viewportWidthDp.isFinite() || viewportWidthDp <= 0f) return null
    val clampedLeft = hingeLeftDp.coerceIn(0f, viewportWidthDp)
    val clampedRight = hingeRightDp.coerceIn(clampedLeft, viewportWidthDp)
    val rightWidth = (viewportWidthDp - clampedRight).coerceAtLeast(0f)
    val hingeWidth = (clampedRight - clampedLeft).coerceAtLeast(0f)
    // Only split into dual book panes when both sides have meaningful display width.
    if (clampedLeft < 120f || rightWidth < 120f) return null
    return BookPostureSplit(
        leftPaneWidthDp = clampedLeft.dp,
        hingeWidthDp = hingeWidth.dp,
        rightPaneWidthDp = rightWidth.dp,
    )
}

/**
 * Observes `currentWindowAdaptiveInfo().windowPosture` and returns the vertical separating hinge
 * bounds when the device is in Foldable Book Posture, or `null` on standard flat displays.
 */
@Composable
internal fun rememberBookPostureSplit(viewportWidthPx: Int): BookPostureSplit? {
    val adaptiveInfo = currentWindowAdaptiveInfo()
    val density = LocalDensity.current
    val verticalHingeBounds: Rect? = adaptiveInfo.windowPosture.hingeList
        .firstOrNull { hinge ->
            hinge.isVertical && (hinge.isSeparating || hinge.isOccluding || hinge.bounds.width > 0f)
        }
        ?.bounds
    return remember(verticalHingeBounds, viewportWidthPx, density) {
        if (verticalHingeBounds == null || viewportWidthPx <= 0) {
            null
        } else {
            with(density) {
                computeBookPostureSplit(
                    viewportWidthDp = viewportWidthPx.toDp().value,
                    hingeLeftDp = verticalHingeBounds.left.toDp().value,
                    hingeRightDp = verticalHingeBounds.right.toDp().value,
                )
            }
        }
    }
}
