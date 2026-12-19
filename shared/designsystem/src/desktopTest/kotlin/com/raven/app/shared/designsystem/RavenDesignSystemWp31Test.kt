package com.raven.app.shared.designsystem

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.icon.RavenIcons
import com.raven.app.shared.designsystem.theme.PlatformOpticalRenderer
import com.raven.app.shared.designsystem.theme.RAVEN_GLASS_FRESNEL_MAX_ALPHA
import com.raven.app.shared.designsystem.theme.RAVEN_GLASS_REFRACTION_MAX_STRENGTH
import com.raven.app.shared.designsystem.theme.RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA
import com.raven.app.shared.designsystem.theme.RavenGlassVariant
import com.raven.app.shared.designsystem.theme.RavenMaterialTier
import com.raven.app.shared.designsystem.theme.allowedTiers
import com.raven.app.shared.designsystem.theme.quantizeGlassRefractionUniforms
import com.raven.app.shared.designsystem.theme.resolveGlassRefractionUniforms
import com.raven.app.shared.designsystem.theme.resolveMaterialSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RavenDesignSystemWp31Test {
    @Test
    fun all_raven_icons_have_valid_24dp_geometry_and_non_empty_paths() {
        val icons = RavenIcons.allIcons()
        assertTrue(icons.size >= 40, "Expected at least 40 icons, got ${icons.size}")
        for ((name, vector) in icons) {
            assertEquals(24.dp, vector.defaultWidth, "$name defaultWidth")
            assertEquals(24.dp, vector.defaultHeight, "$name defaultHeight")
            assertEquals(24f, vector.viewportWidth, "$name viewportWidth")
            assertEquals(24f, vector.viewportHeight, "$name viewportHeight")
            assertTrue(vector.root.size > 0, "$name must contain at least one path node")
        }
    }

    @Test
    fun skiko_sksl_glass_refraction_shader_compiles_and_produces_render_effect() {
        val renderer = PlatformOpticalRenderer(reduceTransparency = false)
        assertTrue(renderer.supportsRuntimeShader, "Skiko SkSL shader must compile cleanly on Desktop")
        assertTrue(renderer.supportsNativeBlur, "Skiko native blur must be supported on Desktop")
        val uniforms = resolveGlassRefractionUniforms(
            width = 320f,
            height = 180f,
            cornerRadiusPx = 24f,
            touch = Offset(120f, 64f),
            touchStrength = 0.2f,
            blurRadiusPx = 12f,
        )
        assertNotNull(renderer.resolveRenderEffect(uniforms), "Expected non-null Skiko RenderEffect")
        assertNotNull(renderer.resolveBlurEffect(12f), "Expected non-null Skiko blur RenderEffect")

        val reduced = PlatformOpticalRenderer(reduceTransparency = true)
        assertFalse(reduced.supportsRuntimeShader)
        assertFalse(reduced.supportsNativeBlur)
        assertNull(reduced.resolveRenderEffect(uniforms))
        assertNull(reduced.resolveBlurEffect(12f))
    }

    @Test
    fun optical_uniforms_sanitize_non_finite_and_out_of_range_values() {
        val sanitized = resolveGlassRefractionUniforms(
            width = Float.NaN,
            height = -50f,
            cornerRadiusPx = Float.POSITIVE_INFINITY,
            refractionStrength = 5f,
            touch = Offset(Float.NEGATIVE_INFINITY, 999f),
            touchStrength = 2f,
            fresnelAlpha = 9f,
            blurRadiusPx = 200f,
        )
        assertEquals(1f, sanitized.width)
        assertEquals(1f, sanitized.height)
        assertEquals(0f, sanitized.cornerRadiusPx)
        assertEquals(RAVEN_GLASS_REFRACTION_MAX_STRENGTH, sanitized.refractionStrength)
        assertEquals(0f, sanitized.touchX)
        assertEquals(1f, sanitized.touchY)
        assertEquals(RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA, sanitized.touchStrength)
        assertEquals(RAVEN_GLASS_FRESNEL_MAX_ALPHA, sanitized.fresnelAlpha)
        assertEquals(80f, sanitized.blurRadiusPx)

        val a = quantizeGlassRefractionUniforms(
            resolveGlassRefractionUniforms(width = 100.1f, height = 50.2f, touchStrength = 0.0005f, touch = Offset(12f, 34f)),
        )
        val b = quantizeGlassRefractionUniforms(
            resolveGlassRefractionUniforms(width = 100.4f, height = 49.9f, touchStrength = 0.001f, touch = Offset(90f, 10f)),
        )
        assertEquals(a, b, "Sub-pixel jitter and negligible touch must quantize identically")
    }

    @Test
    fun optical_variant_tier_resolution_enforces_allowed_tiers() {
        val clearAllowed = RavenGlassVariant.Clear.allowedTiers()
        val regularAllowed = RavenGlassVariant.Regular.allowedTiers()
        assertEquals(setOf(RavenMaterialTier.ULTRA_THIN, RavenMaterialTier.THIN), clearAllowed)
        assertEquals(
            setOf(RavenMaterialTier.REGULAR, RavenMaterialTier.THICK, RavenMaterialTier.ULTRA_THICK),
            regularAllowed,
        )
        assertEquals(
            resolveMaterialSpec(RavenMaterialTier.THIN, RavenGlassVariant.Clear),
            resolveMaterialSpec(RavenMaterialTier.REGULAR, RavenGlassVariant.Clear),
        )
        assertEquals(
            resolveMaterialSpec(RavenMaterialTier.REGULAR, RavenGlassVariant.Regular),
            resolveMaterialSpec(RavenMaterialTier.ULTRA_THIN, RavenGlassVariant.Regular),
        )
    }
}
