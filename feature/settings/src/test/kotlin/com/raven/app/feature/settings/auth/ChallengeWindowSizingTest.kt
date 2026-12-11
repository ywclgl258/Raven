package com.raven.app.feature.settings.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengeWindowSizingTest {

    @Test
    fun `phone keeps the fraction of the screen`() {
        val (width, height) = challengeWindowSize(screenWidthPx = 1080, screenHeightPx = 2400, density = 2.75f)

        assertEquals((1080 * 0.92f).toInt(), width)
        assertEquals((2400 * 0.82f).toInt(), height)
    }

    @Test
    fun `tablet is capped so it stays an overlay card`() {
        val density = 2f
        val (width, height) = challengeWindowSize(screenWidthPx = 2560, screenHeightPx = 1600, density = density)

        assertEquals((560f * density).toInt(), width)
        assertEquals((1600 * 0.82f).toInt(), height)
    }

    @Test
    fun `tiny screens still produce a positive size`() {
        val (width, height) = challengeWindowSize(screenWidthPx = 1, screenHeightPx = 1, density = 0f)

        assertTrue(width >= 1)
        assertTrue(height >= 1)
    }
}
