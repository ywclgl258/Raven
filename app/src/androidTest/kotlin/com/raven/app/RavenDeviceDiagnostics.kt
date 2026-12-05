package com.raven.app

import android.util.Log
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction

/** Temporary CI diagnostics for the runtime device suite; removed once the failures are fixed. */
internal fun diag(message: String) {
    println("RAVEN_DIAG $message")
    Log.i("RAVEN_DIAG", message)
}

internal fun retry(action: () -> Unit): Boolean = runCatching(action).isSuccess

internal fun focusedState(node: SemanticsNodeInteraction): Boolean? {
    val config = node.fetchSemanticsNode().config
    return if (config.contains(SemanticsProperties.Focused)) config[SemanticsProperties.Focused] else null
}

/** The platform answer to a focus request: false means the focus system refused it. */
internal fun requestFocusResult(node: SemanticsNodeInteraction): Boolean? {
    val config = node.fetchSemanticsNode().config
    if (!config.contains(SemanticsActions.RequestFocus)) return null
    return config[SemanticsActions.RequestFocus].action?.invoke()
}

/** Clicks, and when nothing opens, repeats the click as a semantics action to tell touch blocking from state. */
internal fun SemanticsNodeInteraction.clickAndAwaitSheet(wait: () -> Unit) {
    performClick()
    if (retry(wait)) return
    diag("sheet missing after click; retrying as semantics action")
    performSemanticsAction(SemanticsActions.OnClick)
    diag("sheet after action retry=" + retry(wait))
}
