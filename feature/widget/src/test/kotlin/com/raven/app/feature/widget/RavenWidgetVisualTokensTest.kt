package com.raven.app.feature.widget

import com.raven.app.core.designsystem.theme.RavenWidgetTokens
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.0 widget geometry gates: the Glance surface keeps concentric radii from the design-system
 * tokens and every shortcut keeps a distinct icon so the widget stays CVD readable.
 */
class RavenWidgetVisualTokensTest {

    private fun widgetSource(): String {
        val candidates = listOf(
            File("src/main/kotlin/com/raven/app/feature/widget/RavenWidget.kt"),
            File("feature/widget/src/main/kotlin/com/raven/app/feature/widget/RavenWidget.kt"),
        )
        val file = candidates.firstOrNull(File::isFile)
            ?: error("Cannot locate RavenWidget.kt from cwd=${System.getProperty("user.dir")}")
        return file.readText()
    }

    @Test
    fun `outer and inner corner radii stay concentric`() {
        assertEquals(
            "outer radius must equal inner radius plus the outer padding",
            RavenWidgetTokens.InnerCornerRadius + RavenWidgetTokens.OuterPadding,
            RavenWidgetTokens.OuterCornerRadius,
        )
        assertTrue(RavenWidgetTokens.OuterPadding.value > 0f)
        assertTrue(RavenWidgetTokens.OuterCornerRadius.value > RavenWidgetTokens.InnerCornerRadius.value)
    }

    @Test
    fun `widget consumes the design tokens instead of hardcoded radii`() {
        val source = widgetSource()
        assertTrue(source.contains("RavenWidgetTokens.OuterCornerRadius"))
        assertTrue(source.contains("RavenWidgetTokens.InnerCornerRadius"))
        assertTrue(source.contains("RavenWidgetTokens.OuterPadding"))
        assertFalse("hardcoded outer radius", source.contains("cornerRadius(16.dp)"))
        assertFalse("hardcoded inner radius", source.contains("cornerRadius(12.dp)"))
    }

    @Test
    fun `every shortcut keeps a distinct icon for CVD readability`() {
        val icons = widgetShortcutIcons.values
        assertEquals(widgetShortcuts.size, icons.size)
        assertEquals("shortcut icons must stay shape-distinct", icons.size, icons.toSet().size)
        assertTrue(widgetShortcuts.all { it.first in widgetShortcutIcons })
    }
}