package com.raven.app.feature.settings.auth

/** Upper bounds for the floating challenge window, in dp. */
private const val MAX_WIDTH_DP = 560f
private const val MAX_HEIGHT_DP = 760f
private const val WIDTH_FRACTION = 0.92f
private const val HEIGHT_FRACTION = 0.82f

/**
 * Compact window size for the visible challenge: a large fraction of the screen on phones, capped
 * so tablets and desktop-mode windows keep it looking like an overlay card rather than a takeover.
 */
internal fun challengeWindowSize(screenWidthPx: Int, screenHeightPx: Int, density: Float): Pair<Int, Int> {
    val densityScale = density.coerceAtLeast(0.1f)
    val width = minOf(screenWidthPx * WIDTH_FRACTION, MAX_WIDTH_DP * densityScale).toInt()
    val height = minOf(screenHeightPx * HEIGHT_FRACTION, MAX_HEIGHT_DP * densityScale).toInt()
    return width.coerceAtLeast(1) to height.coerceAtLeast(1)
}

/** Applies the compact floating size to a challenge Activity window. */
internal fun android.app.Activity.applyChallengeWindowSize() {
    val metrics = resources.displayMetrics
    val (width, height) = challengeWindowSize(metrics.widthPixels, metrics.heightPixels, metrics.density)
    window.setLayout(width, height)
    window.setGravity(android.view.Gravity.CENTER)
}
