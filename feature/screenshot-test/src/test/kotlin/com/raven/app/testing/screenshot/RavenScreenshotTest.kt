package com.raven.app.testing.screenshot

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ActivityScenario
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class RavenScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    protected abstract fun render(viewport: ScreenshotViewport)

    @Test
    fun compact() = render(ScreenshotViewport(widthDp = 360))

    @Test
    fun medium() = render(ScreenshotViewport(widthDp = 600))

    @Test
    fun expanded() = render(ScreenshotViewport(widthDp = 840))

    @Test
    fun large() = render(ScreenshotViewport(widthDp = 1200))

    @Test
    fun compactWithLargeText() = render(ScreenshotViewport(widthDp = 360, fontScale = 2f))

    protected fun capture(
        surface: String,
        viewport: ScreenshotViewport,
        readyTag: String,
        assertContent: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        val orientation = if (viewport.widthDp > viewport.heightDp) "land" else "port"
        RuntimeEnvironment.setQualifiers("en-rUS-w${viewport.widthDp}dp-h${viewport.heightDp}dp-$orientation-night-mdpi")
        RuntimeEnvironment.setFontScale(viewport.fontScale)

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            var renderedFontScale = 0f
            scenario.onActivity { activity ->
                activity.setContent {
                    val fontScale = LocalDensity.current.fontScale
                    SideEffect { renderedFontScale = fontScale }
                    RavenTheme(reduceTransparency = true, uiSoundEffectsEnabled = false) {
                        CompositionLocalProvider(LocalMotionReduced provides true, content = content)
                    }
                }
            }

            compose.onNodeWithTag(readyTag, useUnmergedTree = true).assertIsDisplayed()
            assertContent()
            val root = compose.onRoot()
            assertEquals(viewport.widthDp, root.fetchSemanticsNode().size.width)
            assertEquals(viewport.fontScale, compose.runOnIdle { renderedFontScale }, 0.001f)
            // maxDistance 容差吸收跨平台字体抗锯齿与亚像素渲染抖动：录制端与 CI 端
            // 实测最多差 4/255（欧氏距离 ≈0.027），0.04f 覆盖全三通道 ±5 级抖动；
            // 真实颜色变化（三通道 ≥6/255 或单通道 ≥11/255）仍会失败。
            root.captureRoboImage(
                "$surface-${viewport.widthDp}dp-font${(viewport.fontScale * 100).toInt()}.png",
                roborazziOptions = RoborazziOptions(
                    compareOptions = RoborazziOptions.CompareOptions(
                        imageComparator = SimpleImageComparator(maxDistance = 0.04f),
                    ),
                ),
            )
        }
    }
}

data class ScreenshotViewport(
    val widthDp: Int,
    val fontScale: Float = 1f,
) {
    val heightDp: Int get() = 900
}
