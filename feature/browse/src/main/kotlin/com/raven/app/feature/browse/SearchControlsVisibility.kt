package com.raven.app.feature.browse

/**
 * Pure keyboard-free logic for the auto-collapsing search controls header.
 *
 * Returning to the first item reveals the controls automatically. The persistent header also
 * lets the user edit the query or filters at the current reading position.
 */
object SearchControlsVisibility {

    /** `true` only when the list is pinned to its very first item with zero offset. */
    fun isAtAbsoluteTop(firstVisibleItemIndex: Int, firstVisibleItemScrollOffset: Int): Boolean =
        firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0

    /**
     * Resolves whether the header should render.
     *
     * @param forcedVisible set when the user explicitly wants the controls (typing, opening the
     *   advanced filters, submitting a search). It is cleared as soon as the list leaves the top.
     * @param atAbsoluteTop whether the active list currently reports its absolute top.
     */
    fun shouldShow(forcedVisible: Boolean, atAbsoluteTop: Boolean): Boolean =
        forcedVisible || atAbsoluteTop

    /** Reveals collapsed controls once deliberate upward scrolling crosses [thresholdPx]. */
    fun shouldRevealOnUpwardScroll(accumulatedUpwardPx: Float, thresholdPx: Float): Boolean =
        thresholdPx > 0f && accumulatedUpwardPx >= thresholdPx
}
