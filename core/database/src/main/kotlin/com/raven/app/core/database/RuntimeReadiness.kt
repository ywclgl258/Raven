package com.raven.app.core.database

import android.content.Context

/** Process services may be recreated before the default storage lease is available. */
interface RuntimeReadiness {
    val runtimeReady: Boolean
}

val Context.isRuntimeReady: Boolean
    get() = (applicationContext as? RuntimeReadiness)?.runtimeReady ?: true
