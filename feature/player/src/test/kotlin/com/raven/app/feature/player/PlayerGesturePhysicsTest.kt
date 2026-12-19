package com.raven.app.feature.player

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.0 player gesture physics and bright-frame dimming gates: the scrubber and full-screen seek
 * drag must route through the design-system gesture physics, and the Clear-glass overlays must
 * activate the 35% dimming layer over bright video frames.
 */
class PlayerGesturePhysicsTest {

    private fun moduleRoot(): File {
        val candidates = listOf(File("."), File("feature/player"), File("../feature/player"))
        return candidates.firstOrNull { File(it, "src/main/kotlin").isDirectory }
            ?: error("Cannot locate feature/player sources from cwd=${System.getProperty("user.dir")}")
    }

    private fun playerSource(fileName: String): String {
        val file = File(moduleRoot(), "src/main/kotlin/com/raven/app/feature/player/$fileName")
        check(file.isFile) { "Missing source $fileName" }
        return file.readText()
    }

    @Test
    fun scrubberUsesGrabOffsetRubberBandAndVelocityProjection() {
        val source = playerSource("PlayerScrubberInput.kt")
        listOf(
            "resolveRavenGrabOffsetPx",
            "applyRavenRubberBandRange",
            "projectRavenReleaseValue",
            "RavenVelocityTracker",
        ).forEach { marker ->
            assertTrue("scrubber must use $marker", source.contains(marker))
        }
        assertTrue("scrubber must record pointer samples", source.contains("addSample(change.position.x"))
    }

    @Test
    fun fullScreenSeekDragProjectsVelocityOnRelease() {
        val drag = playerSource("PlayerDragGesture.kt")
        assertTrue("seek drag must use the shared projection helper", drag.contains("projectRavenReleaseValue("))
        assertTrue("seek drag must read the velocity tracker", drag.contains("seekVelocityTracker.velocityPxPerSecond()"))
        val session = playerSource("PlayerGestureInput.kt")
        assertTrue("drag session must own a velocity tracker", session.contains("seekVelocityTracker"))
        val classifier = playerSource("PlayerGestureClassifier.kt")
        assertTrue("seek drag must seed the tracker on gesture start", classifier.contains("seekVelocityTracker.addSample"))
    }

    @Test
    fun brightFrameDimmingIsDerivedFromSampledLuminance() {
        val sampler = playerSource("PlayerFrameBrightnessSampler.kt")
        assertTrue("sampler must estimate luminance through designsystem", sampler.contains("estimateFrameLuminance"))
        assertTrue("sampler must read the TextureView frame", sampler.contains("getBitmap"))
        val dim = playerSource("PlayerBrightFrameDim.kt")
        assertTrue("dim layer must apply the 35% dim alpha constant", dim.contains("RAVEN_BRIGHT_BACKDROP_DIM_ALPHA"))
        assertTrue("dim layer must consult the bright-frame predicate", dim.contains("isBrightFrameLuminance"))
        val viewport = playerSource("PlayerViewportLayout.kt")
        assertTrue("viewport must render the bright-frame dim layer", viewport.contains("PlayerBrightFrameDimLayer("))
        val frame = playerSource("PlayerFrame.kt")
        assertTrue("frame must feed luminance into overlay state", frame.contains("overlay.frameLuminance"))
        val overlay = playerSource("PlayerScreenInteraction.kt")
        assertTrue("overlay state must hold frame luminance", overlay.contains("frameLuminance"))
    }

    @Test
    fun brightFrameDimOnlyShowsOverActiveBrightChrome() {
        assertTrue(shouldDimBrightPlayerFrame(true, false, false, false, 0.8f))
        assertTrue(shouldDimBrightPlayerFrame(false, true, false, false, 0.8f))
        assertTrue(shouldDimBrightPlayerFrame(false, false, true, false, 0.8f))
        assertFalse("dark frames never dim", shouldDimBrightPlayerFrame(true, true, true, false, 0.3f))
        assertFalse("idle chrome never dims", shouldDimBrightPlayerFrame(false, false, false, false, 0.9f))
        assertFalse("locked chrome never dims", shouldDimBrightPlayerFrame(true, true, true, true, 0.9f))
    }
}