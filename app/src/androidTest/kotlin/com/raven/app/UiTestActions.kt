package com.raven.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.pressBack
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isRoot

internal fun ComposeTestRule.selectDownloadLayout(targetTag: String): SemanticsNodeInteraction {
    val layouts = hasTestTag("downloads_list") or hasTestTag("downloads_waterfall_grid")
    val candidates = onAllNodes(layouts)
    waitUntil("A single download layout is attached", 15_000) {
        candidates.fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1 && onNode(layouts).isDisplayed()
    }
    val previousTag = onNode(layouts).fetchSemanticsNode().config[SemanticsProperties.TestTag]
    if (previousTag != targetTag) {
        onNodeWithTag("library_collection_layout_toggle").performSemanticsAction(SemanticsActions.OnClick)
    }
    val target = onNodeWithTag(targetTag)
    waitUntil("Download layout $previousTag switched to $targetTag", 15_000) {
        onAllNodes(hasTestTag(targetTag)).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1 && target.isDisplayed()
    }
    return target
}

internal fun pressSystemBackOnDialog() {
    onView(isRoot()).inRoot(isDialog()).perform(pressBack())
}
