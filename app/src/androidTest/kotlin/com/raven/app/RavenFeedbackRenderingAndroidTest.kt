package com.raven.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.designsystem.component.RavenSwitch
import com.raven.app.core.designsystem.component.RavenTriStateCheckbox
import com.raven.app.core.designsystem.component.ravenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenLikeBurst
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.designsystem.theme.computeWcagContrastRatio
import com.raven.app.core.designsystem.theme.isRavenDynamicColorSupported
import com.raven.app.core.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.atan2

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class RavenFeedbackRenderingAndroidTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun switchStretchesWhileMovingAndSettlesAfterReversal() {
        val checked = mutableStateOf(false)
        val reducedMotion = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalMotionReduced provides reducedMotion.value) {
                Box(Modifier.background(Color.Black)) {
                    RavenSwitch(checked.value, { checked.value = it }, Modifier.testTag("switch"))
                }
            }
        }
        val toggle = compose.onNodeWithTag("switch")
        val rest = toggle.captureToImage().toPixelMap().switchThumbWidth()
        assertTrue(rest > 0)

        compose.mainClock.autoAdvance = false
        toggle.assertIsOff().performClick()
        compose.mainClock.advanceTimeBy(128)
        toggle.assertIsOn()
        val stretched = toggle.captureToImage().toPixelMap().switchThumbWidth()
        assertEquals(1.35f, stretched.toFloat() / rest, 0.07f)

        toggle.performClick()
        compose.mainClock.advanceTimeBy(1_400)
        toggle.assertIsOff()
        assertEquals(rest.toFloat(), toggle.captureToImage().toPixelMap().switchThumbWidth().toFloat(), 1f)

        compose.runOnIdle { reducedMotion.value = true }
        compose.mainClock.advanceTimeByFrame()
        toggle.performClick()
        compose.mainClock.advanceTimeByFrame()
        toggle.assertIsOn()
        assertEquals(rest.toFloat(), toggle.captureToImage().toPixelMap().switchThumbWidth().toFloat(), 1f)
    }

    @Test
    fun selectionMarksContrastOnTheirOwnFillsAndKeepFocusAndDisabledState() {
        val mode = mutableStateOf(ThemeMode.LIGHT)
        val dynamic = mutableStateOf(false)
        val focusRequester = FocusRequester()
        var disabledClicks = 0
        var windowFocused = false
        var checkedClicks = 0
        compose.setContent {
            RavenTheme(themeMode = mode.value, dynamicColor = dynamic.value, uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(
                    LocalMotionReduced provides true,
                    LocalLayoutDirection provides LayoutDirection.Ltr,
                ) {
                    windowFocused = LocalWindowInfo.current.isWindowFocused
                    Column(Modifier.background(RavenTheme.colors.surface1)) {
                        RavenTriStateCheckbox(
                            state = ToggleableState.On,
                            onClick = { checkedClicks++ },
                            modifier = Modifier.testTag("checked").focusRequester(focusRequester),
                        )
                        RavenTriStateCheckbox(ToggleableState.Indeterminate, {}, Modifier.testTag("mixed"))
                        RavenSwitch(true, {}, Modifier.testTag("enabled_switch"))
                        RavenSwitch(true, { disabledClicks++ }, Modifier.testTag("disabled_switch"), enabled = false)
                    }
                }
            }
        }
        val checked = compose.onNodeWithTag("checked").assertIsOn()
        val mixed = compose.onNodeWithTag("mixed")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Indeterminate))
        val toggle = compose.onNodeWithTag("enabled_switch").assertIsOn()
        val disabled = compose.onNodeWithTag("disabled_switch").assertIsNotEnabled().assertIsOn()
        val dynamicOptions = if (isRavenDynamicColorSupported) listOf(false, true) else listOf(false)
        for (themeMode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            for (useDynamic in dynamicOptions) {
                compose.runOnIdle {
                    mode.value = themeMode
                    dynamic.value = useDynamic
                }
                val theme = "$themeMode dynamic=$useDynamic"
                checked.captureToImage().toPixelMap().assertCheckboxContrast("checkmark $theme", 0.47f, 0.59f)
                mixed.captureToImage().toPixelMap().assertCheckboxContrast("mixed mark $theme", 0.5f, 0.5f)
                toggle.captureToImage().toPixelMap().assertFillContrast("switch thumb $theme", 0.71f, 0.25f, 0.5f)
            }
        }
        compose.runOnIdle { focusRequester.requestFocus() }
        diag("focus windowFocused=" + windowFocused + " checked=" + focusedState(checked))
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        diag("focus after frame checked=" + focusedState(checked))
        diag("focus requester accepted=" + requestFocusResult(checked) + " now=" + focusedState(checked))
        diag("focus enter retry=" + retry { checked.performKeyInput { pressKey(Key.Enter) } } + " clicks=" + checkedClicks)
        checked.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        mixed.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        toggle.assertIsFocused().captureToImage().toPixelMap().assertFillContrast("focused thumb", 0.71f, 0.25f, 0.5f)
        disabled.performTouchInput { click() }.assertIsNotEnabled().assertIsOn()
        compose.runOnIdle { assertEquals(0, disabledClicks) }
    }

    @Test
    fun likeBurstScalesOnlyTheIconAndDrawsEightDots() {
        val reducedMotion = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalMotionReduced provides reducedMotion.value) {
                val burst = rememberRavenLikeBurst()
                Box(
                    Modifier.size(64.dp).background(Color.Black).testTag("burst"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(20.dp)
                            .ravenLikeBurst(burst, Color.Red)
                            .background(Color.White)
                            .clickable(indication = null, interactionSource = null) { burst?.play() }
                            .testTag("like"),
                    )
                }
            }
        }
        val frame = compose.onNodeWithTag("burst")
        val like = compose.onNodeWithTag("like")
        val rest = frame.captureToImage().toPixelMap().brightWidth()
        assertTrue(rest > 0)

        compose.mainClock.autoAdvance = false
        like.performClick()
        compose.mainClock.advanceTimeBy(112)
        val enlarged = frame.captureToImage().toPixelMap()
        assertEquals(1.3f, enlarged.brightWidth().toFloat() / rest, 0.08f)
        assertEquals(8, enlarged.redSectors())

        compose.mainClock.advanceTimeBy(1_600)
        val settled = frame.captureToImage().toPixelMap()
        assertEquals(rest, settled.brightWidth())
        assertEquals(0, settled.redSectors())

        compose.runOnIdle { reducedMotion.value = true }
        compose.mainClock.advanceTimeByFrame()
        like.performClick()
        compose.mainClock.advanceTimeBy(112)
        val reduced = frame.captureToImage().toPixelMap()
        assertEquals(rest, reduced.brightWidth())
        assertEquals(0, reduced.redSectors())
    }
}

private fun PixelMap.pixelAt(x: Float, y: Float): Color = this[(width * x).toInt(), (height * y).toInt()]

private fun PixelMap.assertCheckboxContrast(label: String, markX: Float, row: Float) {
    val mark = pixelAt(markX, row)
    // Sample beside the mark and just inside both ends of the checkbox gradient, below the rim.
    val fills = listOf(pixelAt(0.35f, row), pixelAt(0.5f, 0.34f), pixelAt(0.5f, 0.66f))
    val minimum = fills.minOf { computeWcagContrastRatio(mark, it) }
    assertTrue("$label against the rendered gradient: $minimum", minimum >= 3f)
}

private fun PixelMap.assertFillContrast(label: String, markX: Float, fillX: Float, row: Float) {
    val ratio = computeWcagContrastRatio(pixelAt(markX, row), pixelAt(fillX, row))
    assertTrue("$label against the fill on the same row: $ratio", ratio >= 3f)
}

private fun PixelMap.switchThumbWidth(): Int = (0 until width).count { x ->
    val pixel = this[x, height / 2]
    pixel == RavenColors.InkPrimary || pixel == RavenColors.Canvas
}

private fun PixelMap.brightWidth(): Int = (0 until width).count { x ->
    val pixel = this[x, height / 2]
    pixel.red > 0.8f && pixel.green > 0.8f && pixel.blue > 0.8f
}

private fun PixelMap.redSectors(): Int {
    val sectors = mutableSetOf<Int>()
    for (y in 0 until height) {
        for (x in 0 until width) {
            val pixel = this[x, y]
            if (pixel.red - pixel.green < 0.2f || pixel.red - pixel.blue < 0.2f) continue
            val angle = atan2(y + 0.5 - height / 2.0, x + 0.5 - width / 2.0)
            sectors += ((angle + PI) / (PI / 4)).toInt().coerceIn(0, 7)
        }
    }
    return sectors.size
}
