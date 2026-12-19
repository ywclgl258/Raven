package com.raven.app.core.designsystem.icon

/**
 * Raven (渡鸦) unified custom vector icon system — **Precision Blade & Optical Geometry**.
 *
 * Replaces Material Icons across the application with a cohesive HarmonyOS Dark × Apple HIG ×
 * Netflix Cinema vector family (`24dp` optical grid, `1.75dp` primary stroke, `1.5dp` micro detail,
 * clean optical negative-space cutouts for active [Filled] glyphs, explicit `autoMirror = true` for
 * directional [AutoMirrored] glyphs, and lazy single-allocation caching).
 *
 * Callers only need a single import: `import com.raven.app.core.designsystem.icon.RavenIcons`.
 */

object RavenIcons {
    val Outlined = RavenIconsOutlined
    val Filled = RavenIconsFilled
    val AutoMirrored = RavenIconsAutoMirrored
}
