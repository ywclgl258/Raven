package com.raven.app.core.media.reader

import android.app.ActivityManager
import android.content.Context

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
