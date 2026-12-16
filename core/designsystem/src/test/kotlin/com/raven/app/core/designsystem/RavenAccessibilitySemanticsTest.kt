package com.raven.app.core.designsystem

import androidx.compose.runtime.CompositionLocalMap
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.computeDragSelectRange
import com.raven.app.core.designsystem.component.resolveGroupedRowMetrics
import com.raven.app.core.designsystem.component.resolveGroupedRowValueMaxWidthDp
import com.raven.app.core.designsystem.component.sanitizePastedPin
import com.raven.app.core.designsystem.component.shouldStackGroupedRowValue
import com.raven.app.core.designsystem.theme.LocalHapticEnabled
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenAccessibilitySemanticsTest {

    @Test
    fun `grouped row value max width and stacking rules adapt across 1x and 2x font scale on 320dp and 360dp`() {
        assertEquals(148f, resolveGroupedRowValueMaxWidthDp(availableWidthDp = 360f, fontScale = 1.0f), 1e-4f)
        assertEquals(162f, resolveGroupedRowValueMaxWidthDp(availableWidthDp = 360f, fontScale = 2.0f), 1e-4f)
        assertEquals(144f, resolveGroupedRowValueMaxWidthDp(availableWidthDp = 320f, fontScale = 1.0f), 1e-4f)
        assertEquals(144f, resolveGroupedRowValueMaxWidthDp(availableWidthDp = 320f, fontScale = 2.0f), 1e-4f)

        // 4 spec value lengths on 360dp @ 1.0x
        assertFalse(shouldStackGroupedRowValue("1.25x", availableWidthDp = 360f, fontScale = 1.0f))
        assertFalse(shouldStackGroupedRowValue("1.5 MB / 2.4 GB", availableWidthDp = 360f, fontScale = 1.0f))
        assertTrue(shouldStackGroupedRowValue("2024-01-15 20:30", availableWidthDp = 360f, fontScale = 1.0f))
        assertFalse(shouldStackGroupedRowValue("3 个中文标签", availableWidthDp = 360f, fontScale = 1.0f))

        // 4 spec value lengths on 360dp @ 2.0x
        assertFalse(shouldStackGroupedRowValue("1.25x", availableWidthDp = 360f, fontScale = 2.0f))
        assertTrue(shouldStackGroupedRowValue("1.25x", availableWidthDp = 360f, fontScale = 1.0f, hasTrailingContent = true))
        assertTrue(shouldStackGroupedRowValue("45 MB", availableWidthDp = 380f, fontScale = 1.3f, hasTrailingContent = true))
        assertTrue(shouldStackGroupedRowValue("1.5 MB / 2.4 GB", availableWidthDp = 360f, fontScale = 2.0f))
        assertTrue(shouldStackGroupedRowValue("2024-01-15 20:30", availableWidthDp = 360f, fontScale = 2.0f))
        assertFalse(shouldStackGroupedRowValue("3 个中文标签", availableWidthDp = 360f, fontScale = 2.0f))

        // 320dp @ 2.0x forces stacking for every non-blank value and activates compact chrome metrics
        for (sample in listOf("1.25x", "1.5 MB / 2.4 GB", "2024-01-15 20:30", "3 个中文标签")) {
            assertTrue(
                "Expected stacking on 320dp x 200% for '$sample'",
                shouldStackGroupedRowValue(sample, availableWidthDp = 320f, fontScale = 2.0f),
            )
        }
        assertFalse(shouldStackGroupedRowValue("   ", availableWidthDp = 320f, fontScale = 2.0f))

        val compact = resolveGroupedRowMetrics(availableWidthDp = 320f, fontScale = 2.0f)
        assertTrue(compact.compact)
        assertEquals(24.dp, compact.iconBadgeSize)
        assertEquals(14.dp, compact.iconSize)
        assertEquals(16.dp, compact.chevronSize)
        assertEquals(12.dp, compact.horizontalPadding)

        val standard = resolveGroupedRowMetrics(availableWidthDp = 360f, fontScale = 1.0f)
        assertFalse(standard.compact)
        assertEquals(32.dp, standard.iconBadgeSize)
        assertEquals(18.dp, standard.iconSize)
        assertEquals(20.dp, standard.chevronSize)
        assertEquals(16.dp, standard.horizontalPadding)
    }

    @Test
    fun `sanitizePastedPin strips non-digits and respects maxPinLength`() {
        assertEquals("123456", sanitizePastedPin("12-34 56", maxPinLength = 8))
        assertEquals("1234", sanitizePastedPin("PIN: 12-34-56-78!", maxPinLength = 4))
        assertEquals("12345678", sanitizePastedPin("1234567890", maxPinLength = 8))
        assertEquals("", sanitizePastedPin("abc-def !@#", maxPinLength = 8))
        assertEquals("", sanitizePastedPin("", maxPinLength = 8))
        assertEquals("", sanitizePastedPin("1234", maxPinLength = 0))
    }

    @Test
    fun `computeDragSelectRange normalizes ascending descending and single-item ranges`() {
        assertEquals(2..5, computeDragSelectRange(anchorIndex = 2, currentIndex = 5))
        assertEquals(2..5, computeDragSelectRange(anchorIndex = 5, currentIndex = 2))
        assertEquals(3..3, computeDragSelectRange(anchorIndex = 3, currentIndex = 3))
    }

    @Test
    fun `LocalHapticEnabled defaults to true and remains independent of LocalMotionReduced`() {
        assertNotSame(LocalHapticEnabled, LocalMotionReduced)
        assertTrue(CompositionLocalMap.Empty[LocalHapticEnabled])
        assertFalse(CompositionLocalMap.Empty[LocalMotionReduced])

        val reducedMotionProvided = LocalMotionReduced provides true
        val hapticProvided = LocalHapticEnabled provides true
        assertTrue(reducedMotionProvided.value)
        assertTrue(hapticProvided.value)
    }
}
