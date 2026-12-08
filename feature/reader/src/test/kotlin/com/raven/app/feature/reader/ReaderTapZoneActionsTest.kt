package com.raven.app.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTapZoneActionsTest {

    @Test
    fun `null and blank payloads decode to empty`() {
        assertTrue(TapZoneActionsMap.decode(null).isEmpty)
        assertTrue(TapZoneActionsMap.decode("   ").isEmpty)
    }

    @Test
    fun `corrupt json falls back to empty`() {
        assertTrue(TapZoneActionsMap.decode("{not json").isEmpty)
    }

    @Test
    fun `round trips known regions and actions`() {
        val map = TapZoneActionsMap(
            mapOf(
                TapZoneRegion.LEFT_EDGE to TapZoneMappedAction.PREVIOUS,
                TapZoneRegion.RIGHT_EDGE to TapZoneMappedAction.NEXT,
                TapZoneRegion.CENTER to TapZoneMappedAction.TOGGLE_CHROME,
            ),
        )
        assertEquals(map, TapZoneActionsMap.decode(map.encode()))
    }

    @Test
    fun `unknown region and action keys are dropped`() {
        val decoded = TapZoneActionsMap.decode(
            """{"regions":{"LEFT_EDGE":"NEXT","MYSTERY":"PREVIOUS","CENTER":"EXPLODE"}}""",
        )
        assertEquals(mapOf(TapZoneRegion.LEFT_EDGE to TapZoneMappedAction.NEXT), decoded.actions)
    }

    @Test
    fun `empty map defers to preset`() {
        val resolution = resolveCustomTapAction(0.1f, 0.5f, TapZoneActionsMap.EMPTY)
        assertEquals(CustomTapResolution.Fallback, resolution)
    }

    @Test
    fun `edge zones win and map to reader actions`() {
        val map = TapZoneActionsMap(
            mapOf(
                TapZoneRegion.LEFT_EDGE to TapZoneMappedAction.PREVIOUS,
                TapZoneRegion.CENTER to TapZoneMappedAction.NEXT,
            ),
        )
        assertEquals(CustomTapResolution.Action(TapZoneAction.PREVIOUS), resolveCustomTapAction(0.05f, 0.5f, map))
        assertEquals(CustomTapResolution.Action(TapZoneAction.NEXT), resolveCustomTapAction(0.5f, 0.5f, map))
    }

    @Test
    fun `mapped none swallows the tap and unmapped region falls back`() {
        val map = TapZoneActionsMap(mapOf(TapZoneRegion.RIGHT_EDGE to TapZoneMappedAction.NONE))
        assertEquals(CustomTapResolution.Consumed, resolveCustomTapAction(0.95f, 0.5f, map))
        assertEquals(CustomTapResolution.Fallback, resolveCustomTapAction(0.5f, 0.5f, map))
    }

    @Test
    fun `non finite coordinates fall back`() {
        val map = TapZoneActionsMap(mapOf(TapZoneRegion.CENTER to TapZoneMappedAction.NEXT))
        assertEquals(CustomTapResolution.Fallback, resolveCustomTapAction(Float.NaN, 0.5f, map))
    }
}
