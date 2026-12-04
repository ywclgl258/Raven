package com.raven.app.core.media.reader

import android.app.ActivityManager
import android.content.Context
import kotlin.math.abs

internal fun <T : Any> evictOffscreenPages(
    loadedPages: MutableMap<Int, T>,
    pageNumbers: List<Int>,
    anchorIndex: Int,
    visiblePages: Set<Int>,
    offscreenBudgetBytes: Long,
    evictedPages: MutableSet<Int>,
    byteSizeOf: (T) -> Long,
): Long {
    val nextPage = pageNumbers.getOrNull(anchorIndex + 1)
    val offscreen = loadedPages.keys.filter { it !in visiblePages && it != pageNumbers[anchorIndex] }
        .sortedWith(compareBy<Int> { it != nextPage }
            .thenBy { page ->
                val index = pageNumbers.binarySearch(page)
                if (index >= 0) abs(index - anchorIndex) else Int.MAX_VALUE
            }
            .thenBy { it })

    var usedBytes = 0L
    for (page in offscreen) {
        val item = loadedPages[page] ?: continue
        val size = byteSizeOf(item).coerceAtLeast(0L)
        if (page != nextPage && (usedBytes > offscreenBudgetBytes || size > offscreenBudgetBytes - usedBytes)) {
            // Evict the reference only. The RenderThread can still be drawing the bitmap.
            loadedPages.remove(page)
            evictedPages.add(page)
        } else {
            usedBytes += size
        }
    }
    return usedBytes
}

internal fun readerOffscreenBudget(isLowRam: Boolean, densityDpi: Int, smallestWidthDp: Int): Long = when {
    isLowRam -> ReaderBuffer.LOW_RAM_OFFSCREEN_BUDGET_BYTES
    smallestWidthDp >= 600 && densityDpi >= 320 -> ReaderBuffer.HIGH_DENSITY_TABLET_OFFSCREEN_BUDGET_BYTES
    smallestWidthDp >= 600 -> ReaderBuffer.TABLET_OFFSCREEN_BUDGET_BYTES
    else -> ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES
}

internal fun readerOffscreenBudget(context: Context?): Long {
    if (context == null) return ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES
    val isLowRam = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: false
    val config = context.resources?.configuration
    return readerOffscreenBudget(isLowRam, config?.densityDpi ?: 0, config?.smallestScreenWidthDp ?: 0)
}
