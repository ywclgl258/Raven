package com.raven.app

import android.app.Activity
import android.app.Application
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Verifies the window helpers that drive edge-to-edge chrome, brightness and keep-screen-on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MediaWindowAppearanceTest {

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    @Test
    fun keepMediaScreenOnTogglesTheWindowFlag() {
        val window = activity().window

        window.keepMediaScreenOn(true)
        assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)

        window.keepMediaScreenOn(false)
        assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    @Test
    fun applyMediaBrightnessClampsAndRestoresTheSystemDefault() {
        val window = activity().window

        window.applyMediaBrightness(0.35f)
        assertEquals(0.35f, window.attributes.screenBrightness, 0.0001f)

        window.applyMediaBrightness(5f)
        assertEquals(1f, window.attributes.screenBrightness, 0.0001f)

        window.applyMediaBrightness(0f)
        assertEquals(0.01f, window.attributes.screenBrightness, 0.0001f)

        window.applyMediaBrightness(-1f)
        assertEquals(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE, window.attributes.screenBrightness, 0.0001f)
    }

    @Test
    fun edgeToEdgeEntryUsesLightIconsOnTransparentSystemBars() {
        val activity = activity()
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = true

        activity.window.enableRavenEdgeToEdge()

        assertFalse(controller.isAppearanceLightStatusBars)
        assertFalse(controller.isAppearanceLightNavigationBars)
    }

    @Test
    fun systemBarAppearanceAppliesEachIconModeIndependently() {
        val activity = activity()
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)

        activity.window.applySystemBarAppearance(darkStatusIcons = true, darkNavigationIcons = false)
        assertTrue(controller.isAppearanceLightStatusBars)
        assertFalse(controller.isAppearanceLightNavigationBars)

        activity.window.applySystemBarAppearance(darkStatusIcons = false, darkNavigationIcons = true)
        assertFalse(controller.isAppearanceLightStatusBars)
        assertTrue(controller.isAppearanceLightNavigationBars)
    }

    @Test
    fun showSystemBarsKeepsTransientSwipeBehaviourForBothStates() {
        val activity = activity()
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)

        activity.window.showSystemBars(false)
        assertEquals(
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE,
            controller.systemBarsBehavior,
        )

        activity.window.showSystemBars(true)
        assertEquals(
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE,
            controller.systemBarsBehavior,
        )
    }
}
