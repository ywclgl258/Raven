package com.raven.app.core.designsystem.component

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RavenWorkAmbientTest {

    @Test
    fun tintIsDroppedUnderReducedTransparency() {
        assertNull(workAmbientTint(Color.Red, reduced = true))
    }

    @Test
    fun tintIsDroppedUntilTheCoverTintResolves() {
        assertNull(workAmbientTint(null, reduced = false))
    }

    @Test
    fun tintSurvivesOnTheStandardPath() {
        val tint = Color.Red
        assertEquals(tint, workAmbientTint(tint, reduced = false))
    }

    @Test
    fun bandFadesOutAcrossTheScrollThreshold() {
        assertEquals(1f, workAmbientAlpha(0f), 0f)
        assertEquals(0.5f, workAmbientAlpha(0.5f), 0.0001f)
        assertEquals(0f, workAmbientAlpha(1f), 0f)
        assertEquals(0f, workAmbientAlpha(1.8f), 0f)
    }

    @Test
    fun nonFiniteScrollFractionKeepsTheBandVisible() {
        assertEquals(1f, workAmbientAlpha(Float.NaN), 0f)
        assertEquals(1f, workAmbientAlpha(Float.POSITIVE_INFINITY), 0f)
    }
}
