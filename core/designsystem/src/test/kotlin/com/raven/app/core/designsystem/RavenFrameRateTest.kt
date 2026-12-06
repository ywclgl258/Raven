package com.raven.app.core.designsystem

import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.motion.AmbientFrameGate
import com.raven.app.core.designsystem.motion.RAVEN_STEPPED_PROGRESS_STEPS
import com.raven.app.core.designsystem.motion.ambientPingPong
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.motion.runSteppedProgress
import com.raven.app.core.designsystem.motion.steppedProgress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenFrameRateTest {

    private fun vsync(hz: Double): Long = (1_000_000_000.0 / hz).toLong()

    private fun emittedFrames(gate: AmbientFrameGate, intervalNanos: Long, frames: Int): List<Long> =
        (1..frames).map { gate.onFrame(intervalNanos) }.filter { it > 0L }

    @Test
    fun `120Hz ambient loop draws every second vsync and keeps total elapsed time`() {
        val interval = vsync(120.0)
        val emitted = emittedFrames(AmbientFrameGate(60), interval, frames = 120)
        assertEquals(60, emitted.size)
        assertEquals(interval * 120, emitted.sum())
    }

    @Test
    fun `144Hz caps near 72fps while 90Hz and 60Hz keep every frame`() {
        assertEquals(72, emittedFrames(AmbientFrameGate(60), vsync(144.0), frames = 144).size)
        assertEquals(90, emittedFrames(AmbientFrameGate(60), vsync(90.0), frames = 90).size)
        assertEquals(60, emittedFrames(AmbientFrameGate(60), vsync(60.0), frames = 60).size)
    }

    @Test
    fun `micro accents at 30fps divide a 120Hz panel by four`() {
        assertEquals(30, emittedFrames(AmbientFrameGate(30), vsync(120.0), frames = 120).size)
    }

    @Test
    fun `LTPO drop to 60Hz switches the gate back to every frame`() {
        val gate = AmbientFrameGate(60)
        emittedFrames(gate, vsync(120.0), frames = 60)
        val afterDrop = emittedFrames(gate, vsync(60.0), frames = 60)
        assertTrue("expected near every frame after the panel drops, got ${afterDrop.size}", afterDrop.size >= 55)
    }

    @Test
    fun `stalled frame is clamped and invalid intervals are ignored`() {
        val gate = AmbientFrameGate(60)
        assertEquals(50_000_000L, gate.onFrame(2_000_000_000L))
        assertEquals(0L, gate.onFrame(0L))
        assertEquals(0L, gate.onFrame(-5L))
    }

    @Test
    fun `ping pong matches a reversed repeatable tween`() {
        val linear: (Float) -> Float = { it }
        assertEquals(0f, ambientPingPong(0f, 2f, linear), 1e-4f)
        assertEquals(0.5f, ambientPingPong(1f, 2f, linear), 1e-4f)
        assertEquals(1f, ambientPingPong(2f, 2f, linear), 1e-4f)
        assertEquals(0.5f, ambientPingPong(3f, 2f, linear), 1e-4f)
        assertEquals(0f, ambientPingPong(4f, 2f, linear), 1e-4f)
        assertEquals(0f, ambientPingPong(Float.NaN, 2f, linear), 0f)
        assertEquals(0f, ambientPingPong(1f, 0f, linear), 0f)
    }

    @Test
    fun `stepped progress is monotonic and ends exactly at one`() {
        assertEquals(180, RAVEN_STEPPED_PROGRESS_STEPS)
        assertEquals(0f, steppedProgress(0, 180), 0f)
        assertEquals(0.5f, steppedProgress(90, 180), 1e-6f)
        assertEquals(1f, steppedProgress(180, 180), 0f)
        assertEquals(1f, steppedProgress(200, 180), 0f)
        assertEquals(1f, steppedProgress(3, 0), 0f)

        val values = mutableListOf<Float>()
        runBlocking { runSteppedProgress(totalMillis = 160L, steps = 10) { values += it } }
        assertEquals(11, values.size)
        assertEquals(0f, values.first(), 0f)
        assertEquals(1f, values.last(), 0f)
        assertTrue(values.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun `frame rate vote is a no-op before Android 15`() {
        assertSame(Modifier, Modifier.ravenMotionFrameRate(active = true, withLayer = true, sdkInt = 34))
        assertNotSame(Modifier, Modifier.ravenMotionFrameRate(active = true, withLayer = true, sdkInt = 35))
        // Inactive keeps the same layer so toggling never churns the RenderNode.
        assertNotSame(Modifier, Modifier.ravenMotionFrameRate(active = false, withLayer = true, sdkInt = 35))
        assertSame(Modifier, Modifier.ravenMotionFrameRate(active = false, withLayer = false, sdkInt = 35))
    }
}
