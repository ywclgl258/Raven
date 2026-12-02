package com.raven.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.designsystem.component.RavenSwitch
import com.raven.app.core.designsystem.component.ravenLikeBurst
import com.raven.app.core.designsystem.component.rememberRavenLikeBurst
import com.raven.app.core.designsystem.theme.LocalMotionReduced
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
        val rest = toggle.captureToImage().toPixelMap().brightWidth()
        assertTrue(rest > 0)

        compose.mainClock.autoAdvance = false
        toggle.assertIsOff().performClick()
        compose.mainClock.advanceTimeBy(128)
        toggle.assertIsOn()
        val stretched = toggle.captureToImage().toPixelMap().brightWidth()
        assertEquals(1.35f, stretched.toFloat() / rest, 0.07f)

        toggle.performClick()
        compose.mainClock.advanceTimeBy(1_400)
        toggle.assertIsOff()
        assertEquals(rest.toFloat(), toggle.captureToImage().toPixelMap().brightWidth().toFloat(), 1f)

        compose.runOnIdle { reducedMotion.value = true }
        compose.mainClock.advanceTimeByFrame()
        toggle.performClick()
        compose.mainClock.advanceTimeByFrame()
        toggle.assertIsOn()
        assertEquals(rest.toFloat(), toggle.captureToImage().toPixelMap().brightWidth().toFloat(), 1f)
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
