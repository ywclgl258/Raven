package com.raven.app

import android.os.Build
import android.view.Window
import android.view.WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS
import android.view.WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal fun Window.enableRavenEdgeToEdge() {
    WindowCompat.enableEdgeToEdge(this)
    applySystemBarAppearance(darkStatusIcons = false, darkNavigationIcons = false)
}

internal fun Window.applySystemBarAppearance(darkStatusIcons: Boolean, darkNavigationIcons: Boolean) {
    val controller = WindowCompat.getInsetsController(this, decorView)
    controller.isAppearanceLightStatusBars = darkStatusIcons
    controller.isAppearanceLightNavigationBars = darkNavigationIcons
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        val captionMask = APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND or APPEARANCE_LIGHT_CAPTION_BARS
        val captionIcons = if (darkStatusIcons) APPEARANCE_LIGHT_CAPTION_BARS else 0
        insetsController?.setSystemBarsAppearance(
            APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND or captionIcons,
            captionMask,
        )
    }
}

internal fun Window.showSystemBars(visible: Boolean) {
    val controller = WindowCompat.getInsetsController(this, decorView)
    controller.systemBarsBehavior =
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (visible) {
        controller.show(WindowInsetsCompat.Type.systemBars())
    } else {
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

internal fun Window.applyMediaBrightness(value: Float) {
    val attrs = attributes
    attrs.screenBrightness = if (value < 0f) {
        WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    } else {
        value.coerceIn(0.01f, 1.0f)
    }
    attributes = attrs
}

internal fun Window.keepMediaScreenOn(enabled: Boolean) {
    if (enabled) {
        addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
