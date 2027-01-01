package com.raven.app.feature.reader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlingBrakeTapGuardTest {

    @Test
    fun tapDuringDragInitiatedFlingIsConsumedOnce() {
        val guard = FlingBrakeTapGuard(flingToleranceMs = 120L, flingAfterDragWindowMs = 1_000L)
        guard.recordScroll(isDrag = true, atMs = 1_000L)
        guard.recordScroll(isDrag = false, atMs = 1_200L)
        guard.onPointerDown(atMs = 1_280L)

        assertTrue(guard.consumeTap())
        assertFalse(guard.consumeTap())
    }

    @Test
    fun tapAfterTolerancePassesThrough() {
        val guard = FlingBrakeTapGuard(flingToleranceMs = 120L, flingAfterDragWindowMs = 1_000L)
        guard.recordScroll(isDrag = true, atMs = 1_000L)
        guard.recordScroll(isDrag = false, atMs = 1_100L)
        guard.onPointerDown(atMs = 1_300L)

        assertFalse(guard.consumeTap())
    }

    @Test
    fun programmaticScrollWithoutPrecedingDragDoesNotArmGuard() {
        val guard = FlingBrakeTapGuard(flingToleranceMs = 120L, flingAfterDragWindowMs = 1_000L)
        guard.recordScroll(isDrag = false, atMs = 2_000L)
        guard.onPointerDown(atMs = 2_050L)

        assertFalse(guard.consumeTap())
    }

    @Test
    fun newDragClearsArmedState() {
        val guard = FlingBrakeTapGuard(flingToleranceMs = 120L, flingAfterDragWindowMs = 1_000L)
        guard.recordScroll(isDrag = true, atMs = 1_000L)
        guard.recordScroll(isDrag = false, atMs = 1_100L)
        guard.onPointerDown(atMs = 1_150L)
        guard.recordScroll(isDrag = true, atMs = 1_160L)

        assertFalse(guard.consumeTap())
    }
}
