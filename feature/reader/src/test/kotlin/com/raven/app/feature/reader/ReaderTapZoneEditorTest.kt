package com.raven.app.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderTapZoneEditorTest {

    @Test
    fun `setting a region adds it to the map`() {
        val map = null.withRegion(TapZoneRegion.LEFT_EDGE, TapZoneMappedAction.PREVIOUS)
        assertEquals(mapOf(TapZoneRegion.LEFT_EDGE to TapZoneMappedAction.PREVIOUS), map?.actions)
    }

    @Test
    fun `clearing the last region collapses to null`() {
        val map = TapZoneActionsMap(mapOf(TapZoneRegion.CENTER to TapZoneMappedAction.NONE))
        assertNull(map.withRegion(TapZoneRegion.CENTER, null))
    }

    @Test
    fun `clearing one region keeps the rest`() {
        val map = TapZoneActionsMap(
            mapOf(
                TapZoneRegion.LEFT_EDGE to TapZoneMappedAction.PREVIOUS,
                TapZoneRegion.RIGHT_EDGE to TapZoneMappedAction.NEXT,
            ),
        )
        val next = map.withRegion(TapZoneRegion.LEFT_EDGE, null)
        assertEquals(mapOf(TapZoneRegion.RIGHT_EDGE to TapZoneMappedAction.NEXT), next?.actions)
    }

    @Test
    fun `overwriting a region replaces its action`() {
        val map = TapZoneActionsMap(mapOf(TapZoneRegion.TOP_EDGE to TapZoneMappedAction.NEXT))
        val next = map.withRegion(TapZoneRegion.TOP_EDGE, TapZoneMappedAction.TOGGLE_CHROME)
        assertEquals(mapOf(TapZoneRegion.TOP_EDGE to TapZoneMappedAction.TOGGLE_CHROME), next?.actions)
    }
}
