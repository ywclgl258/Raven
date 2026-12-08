package com.raven.app.core.designsystem.component

import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import java.util.function.Consumer

@RequiresApi(Build.VERSION_CODES.S)
internal object Api31WindowBlurBridge {
    fun isCrossWindowBlurEnabled(windowManager: WindowManager?): Boolean =
        runCatching { windowManager?.isCrossWindowBlurEnabled == true }.getOrDefault(false)

    fun addListener(
        windowManager: WindowManager,
        listener: Consumer<Boolean>,
    ): Boolean = runCatching {
        windowManager.addCrossWindowBlurEnabledListener(listener)
        true
    }.getOrDefault(false)

    fun removeListener(
        windowManager: WindowManager,
        listener: Consumer<Boolean>,
    ) {
        runCatching {
            windowManager.removeCrossWindowBlurEnabledListener(listener)
        }
    }

    /**
     * Applies [resolved] blur settings to [window]. Returns the prior `dimAmount` if overridden so
     * it can be restored cleanly on dispose.
     */
    fun apply(window: Window, resolved: RavenResolvedWindowBlur): Float? = runCatching {
        val attrs = window.attributes
        val previousDim = if (resolved.dimAmount != null) attrs.dimAmount else null
        if (resolved.enabled && resolved.blurBehindRadiusPx > 0) {
            attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            attrs.blurBehindRadius = resolved.blurBehindRadiusPx
        } else {
            attrs.flags = attrs.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            attrs.blurBehindRadius = 0
        }
        resolved.dimAmount?.let { dim ->
            attrs.dimAmount = dim
        }
        window.attributes = attrs
        if (resolved.enabled && resolved.backgroundBlurRadiusPx > 0) {
            window.setBackgroundBlurRadius(resolved.backgroundBlurRadiusPx)
        } else {
            window.setBackgroundBlurRadius(0)
        }
        previousDim
    }.getOrNull()

    fun clear(window: Window, restoreDimAmount: Float?) {
        runCatching {
            val attrs = window.attributes
            attrs.flags = attrs.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            attrs.blurBehindRadius = 0
            if (restoreDimAmount != null && restoreDimAmount.isFinite()) {
                attrs.dimAmount = restoreDimAmount
            }
            window.attributes = attrs
            window.setBackgroundBlurRadius(0)
        }
    }
}
