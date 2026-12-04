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

    /**
     * Whether a scroll report from the body should revoke a pending [forcedVisible] reveal.
     * Only a confirmed departure from the top revokes it; staying at the top or a transient
     * index tick does not.
     */
    fun revokesForcedReveal(previousAtTop: Boolean, currentAtTop: Boolean, forcedVisible: Boolean): Boolean =
        forcedVisible && previousAtTop && !currentAtTop
}
