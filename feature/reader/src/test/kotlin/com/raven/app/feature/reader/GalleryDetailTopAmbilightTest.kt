package com.raven.app.feature.reader

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryDetailTopAmbilightTest {

    @Test
    fun tintIsDroppedUnderReducedTransparency() {
        assertNull(galleryTopAmbilightTint(Color.Red, reduceTransparency = true))
    }

    @Test
    fun tintIsDroppedUntilTheCoverTintResolves() {
        assertNull(galleryTopAmbilightTint(null, reduceTransparency = false))
    }

    @Test
    fun tintSurvivesOnTheStandardPath() {
        val tint = Color(0xFF7A2E36)
        assertEquals(tint, galleryTopAmbilightTint(tint, reduceTransparency = false))
    }

    @Test
    fun bandFadesOutAcrossTheScrollThreshold() {
        assertEquals(1f, galleryTopAmbilightAlpha(0f), 0f)
        assertEquals(0.5f, galleryTopAmbilightAlpha(0.5f), 0.0001f)
        assertEquals(0f, galleryTopAmbilightAlpha(1f), 0f)
        assertEquals(0f, galleryTopAmbilightAlpha(1.8f), 0f)
    }

    @Test
    fun nonFiniteScrollFractionKeepsTheBandVisible() {
        assertEquals(1f, galleryTopAmbilightAlpha(Float.NaN), 0f)
        assertEquals(1f, galleryTopAmbilightAlpha(Float.POSITIVE_INFINITY), 0f)
    }
}
