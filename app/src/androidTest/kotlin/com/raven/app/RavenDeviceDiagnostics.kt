package com.raven.app

import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction

/** Temporary CI diagnostics for the runtime device suite; removed once the failures are fixed. */
internal fun diag(message: String) {
    println("RAVEN_DIAG $message")
    Log.i("RAVEN_DIAG", message)
}

internal fun focusedState(node: SemanticsNodeInteraction): Boolean? {
    val config = node.fetchSemanticsNode().config
    return if (config.contains(SemanticsProperties.Focused)) config[SemanticsProperties.Focused] else null
}
