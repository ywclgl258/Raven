package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate

/** v4.0 Liquid Glass semantic variant: Regular for text-dense chrome, Clear for high-visual media HUDs. */
enum class RavenGlassVariant { Regular, Clear }

/** Maps [RavenGlassVariant] to the default [RavenMaterialTier] for its chrome role. */
fun RavenGlassVariant.defaultMaterialTier(): RavenMaterialTier = when (this) {
    RavenGlassVariant.Regular -> RavenMaterialTier.REGULAR
    RavenGlassVariant.Clear -> RavenMaterialTier.THIN
}

/** Maps [RavenGlassVariant] to its allowed optical tiers per DESIGN_SYSTEM v4.0 section 5.3. */
fun RavenGlassVariant.allowedTiers(): Set<RavenMaterialTier> = when (this) {
    RavenGlassVariant.Regular -> setOf(RavenMaterialTier.REGULAR, RavenMaterialTier.THICK, RavenMaterialTier.ULTRA_THICK)
    RavenGlassVariant.Clear -> setOf(RavenMaterialTier.ULTRA_THIN, RavenMaterialTier.THIN)
}

/** Optical material levels, from the most translucent to the most opaque. */
enum class RavenMaterialTier {
    ULTRA_THIN,
    THIN,
    REGULAR,
    THICK,
    ULTRA_THICK,
}

/** Minimum readable ink level guaranteed over a [RavenMaterialTier] frosted surface. */
enum class RavenInkLevel { Primary, Secondary, Tertiary }

/** Optical gradient stops, rim alphas, blur sigma, saturation and no-blur compensation for a [RavenMaterialTier]. */
@Immutable
data class RavenMaterialSpec(
    val topAlpha: Float,
    val bottomAlpha: Float,
    val rimTopAlpha: Float,
    val rimBottomAlpha: Float,
    val blurRadius: Dp,
    val saturation: Float,
    val tintAlpha: Float,
    val noBlurTintAlpha: Float,
    val noBlurRimTopAlpha: Float,
    val minTextLevel: RavenInkLevel,
)

@Composable
internal fun rememberLiveGlassSlot(budget: RavenGlassBudget?): Boolean {
    val acquired = remember(budget) { budget.acquireLiveGlass() }
    DisposableEffect(budget, acquired) {
        onDispose { if (acquired) budget.releaseLiveGlass() }
    }
    return acquired
}

/** Applies optical frost under content while keeping the foreground crisp. */
@Composable
fun Modifier.ravenFrostedSurface(
    reduceTransparency: Boolean = LocalReduceTransparency.current,
    shape: Shape = RavenShapes.CardShape,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 1.dp,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
    variant: RavenGlassVariant = if (tier in RavenGlassVariant.Clear.allowedTiers()) RavenGlassVariant.Clear else RavenGlassVariant.Regular,
    brightBackdrop: Boolean = false,
): Modifier {
    val colors = LocalRavenColors.current
    val frosted = RavenMotion.supportsOpticalFrost(reduceTransparency)
    val noBlurLook = !RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency)
    val darkTheme = LocalRavenDarkTheme.current
    val resolvedSpec = resolveVariantTierSpec(tier, variant)
    val liveGlass = rememberLiveGlassSlot(LocalRavenGlassBudget.current)
    if (!liveGlass) return clip(shape).background(colors.surface2, shape)
    return clip(shape)
        .opticalBackground(colors, shape, resolvedSpec, frosted, darkTheme, noBlurLook, variant, brightBackdrop)
        .liquidGlassSpecularSheen(frosted, darkTheme)
        .opticalBorder(colors, shape, resolvedSpec, frosted, darkTheme, borderColor, borderWidth, noBlurLook)
}

/** Draws the standalone background of a frosted surface using multi-stop eased gradients. */
@Composable
fun Modifier.ravenFrostedBackdropLayer(
    reduceTransparency: Boolean = LocalReduceTransparency.current,
    shape: Shape = RavenShapes.CardShape,
    @Suppress("UNUSED_PARAMETER") blurRadius: Dp = RavenMotion.DefaultFrostBlurRadius,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
): Modifier {
    val colors = LocalRavenColors.current
    val frosted = RavenMotion.supportsOpticalFrost(reduceTransparency)
    val darkTheme = LocalRavenDarkTheme.current
    return clip(shape)
        .opticalBackground(
            colors = colors,
            shape = shape,
            spec = RavenMotion.materialSpec(tier),
            frosted = frosted,
            darkTheme = darkTheme,
            noBlurLook = !RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency),
        )
        .liquidGlassSpecularSheen(frosted, darkTheme)
}

/** Draws a separate frosted backdrop layer beneath [content]. */
@Composable
fun RavenFrostedBox(
    modifier: Modifier = Modifier,
    shape: Shape = RavenShapes.CardShape,
    reduceTransparency: Boolean = LocalReduceTransparency.current,
    blurRadius: Dp = RavenMotion.DefaultFrostBlurRadius,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 1.5.dp,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val frosted = RavenMotion.supportsOpticalFrost(reduceTransparency)
    val noBlurLook = !RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency)
    val darkTheme = LocalRavenDarkTheme.current
    val spec = RavenMotion.materialSpec(tier)
    Box(
        modifier = modifier.clip(shape)
            .opticalBorder(colors, shape, spec, frosted, darkTheme, borderColor, borderWidth, noBlurLook),
        contentAlignment = contentAlignment,
    ) {
        Box(
            modifier = Modifier.matchParentSize().ravenFrostedBackdropLayer(
                reduceTransparency = reduceTransparency,
                shape = shape,
                blurRadius = blurRadius,
                tier = tier,
            ),
        )
        content()
    }
}

internal fun resolveOpticalBackdropAlphas(
    spec: RavenMaterialSpec,
    darkTheme: Boolean,
    noBlurLook: Boolean = false,
): Pair<Float, Float> {
    val rawTop = if (noBlurLook) spec.noBlurTintAlpha else spec.topAlpha
    val rawBottom = if (noBlurLook) (spec.noBlurTintAlpha + 0.06f).coerceAtMost(1f) else spec.bottomAlpha
    val topAlpha = if (darkTheme) rawTop else rawTop.coerceAtLeast(0.92f)
    val bottomAlpha = if (darkTheme) rawBottom else rawBottom.coerceAtLeast(0.92f)
    return topAlpha to bottomAlpha
}

private fun Modifier.opticalBackground(
    colors: RavenExtendedColors,
    shape: Shape,
    spec: RavenMaterialSpec,
    frosted: Boolean,
    darkTheme: Boolean,
    noBlurLook: Boolean = false,
    variant: RavenGlassVariant = RavenGlassVariant.Regular,
    brightBackdrop: Boolean = false,
    liveBackdropActive: Boolean = false,
): Modifier {
    if (!frosted) return background(colors.frostedFallbackScrim, shape)

    val (rawTop, rawBottom) = resolveOpticalBackdropAlphas(spec, darkTheme, noBlurLook)
    val backdropScale = when {
        !liveBackdropActive || !darkTheme -> 1f
        variant == RavenGlassVariant.Clear -> 0.58f
        else -> 0.72f
    }
    val topAlpha = rawTop * backdropScale
    val bottomAlpha = rawBottom * backdropScale
    val dimAlpha = resolveClearVariantDimAlpha(variant, brightBackdrop)
    val topSurface = if (darkTheme) colors.surface2 else colors.surface3
    val midSurface = if (darkTheme) colors.surface1 else colors.surface2
    val base = background(
        brush = RavenEasedGradient.vertical(
            listOf(
                topSurface.copy(alpha = (topAlpha * 0.88f).coerceIn(0f, 1f)),
                midSurface.copy(alpha = topAlpha),
                colors.surface1.copy(alpha = (topAlpha + bottomAlpha) * 0.5f),
                colors.surface1.copy(alpha = bottomAlpha),
                colors.canvas.copy(alpha = (bottomAlpha * 0.94f).coerceIn(0f, 1f)),
            ),
        ),
        shape = shape,
    )
    return if (dimAlpha > 0f) base.background(colors.canvas.copy(alpha = dimAlpha), shape) else base
}

/** v4.0 rule: `Clear` over a bright backdrop adds a 35% black dimming layer; `Regular` never dims. */
fun resolveClearVariantDimAlpha(variant: RavenGlassVariant, brightBackdrop: Boolean): Float =
    if (variant == RavenGlassVariant.Clear && brightBackdrop) RAVEN_BRIGHT_BACKDROP_DIM_ALPHA else 0f

/** Clamps a requested [tier] into the allowed material tiers for its [variant]. */
fun resolveVariantTierSpec(tier: RavenMaterialTier, variant: RavenGlassVariant): RavenMaterialSpec {
    val allowed = variant.allowedTiers()
    val coerced = if (tier in allowed) tier else when (variant) {
        RavenGlassVariant.Regular -> when (tier) {
            RavenMaterialTier.ULTRA_THIN, RavenMaterialTier.THIN -> RavenMaterialTier.REGULAR
            else -> tier
        }
        RavenGlassVariant.Clear -> when (tier) {
            RavenMaterialTier.REGULAR -> RavenMaterialTier.THIN
            else -> RavenMaterialTier.ULTRA_THIN
        }
    }
    return RavenMotion.materialSpec(coerced)
}

/** Standalone Liquid Glass container resolving variant, tier, live backdrop blur/refraction, and specular rim. */
@Composable
fun RavenGlassSurface(
    modifier: Modifier = Modifier,
    variant: RavenGlassVariant = RavenGlassVariant.Regular,
    tier: RavenMaterialTier = variant.defaultMaterialTier(),
    shape: Shape = RavenShapes.CardShape,
    brightBackdrop: Boolean = false,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 1.dp,
    contentAlignment: Alignment = Alignment.TopStart,
    refractionCornerRadius: Dp = 24.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val frosted = RavenMotion.supportsOpticalFrost(reduceTransparency)
    val noBlurLook = !RavenMotion.supportsNativeBlur(reduceTransparency = reduceTransparency)
    val darkTheme = LocalRavenDarkTheme.current
    val spec = resolveVariantTierSpec(tier, variant)
    val liveGlass = rememberLiveGlassSlot(LocalRavenGlassBudget.current)
    val backdrop = LocalRavenGlassBackdrop.current
    val surfaceOriginHolder = remember { OffsetHolder() }
    val refraction = rememberRavenGlassRefractionState(liveGlass, frosted, reduceTransparency, motionReduced)
    val hasBackdrop = liveGlass && frosted && backdrop != null
    Box(
        modifier = modifier
            .onGloballyPositioned { surfaceOriginHolder.value = it.positionInRoot() }
            .ravenMotionFrameRate(active = !motionReduced && refraction.isAnimating(), withLayer = false)
            .then(if (liveGlass) Modifier.ravenElevation(RavenElevationLevel.Chrome, cornerRadius = refractionCornerRadius) else Modifier)
            .clip(shape)
            .then(refraction.touchObserver),
        contentAlignment = contentAlignment,
    ) {
        if (liveGlass) {
            val sampledBackdrop = if (frosted && backdrop != null) {
                Modifier.clipToBounds().drawBehind {
                    if (!backdrop.hasRecordedContent) return@drawBehind
                    val origin = surfaceOriginHolder.value
                    clipRect(0f, 0f, size.width, size.height) {
                        translate(left = backdrop.originInRoot.x - origin.x, top = backdrop.originInRoot.y - origin.y) {
                            drawLayer(backdrop.layer)
                        }
                    }
                }
            } else {
                Modifier
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .ravenGlassRefractionLayer(refraction, refractionCornerRadius, colors.lightRimTop, blurRadius = if (hasBackdrop) spec.blurRadius else 0.dp)
                    .clip(shape)
                    .then(sampledBackdrop)
                    .opticalBackground(colors, shape, spec, frosted, darkTheme, noBlurLook, variant, brightBackdrop, hasBackdrop)
                    .liquidGlassSpecularSheen(frosted, darkTheme)
                    .opticalBorder(colors, shape, spec, frosted, darkTheme, borderColor, borderWidth, noBlurLook),
            )
        } else {
            Box(modifier = Modifier.matchParentSize().clip(shape).background(colors.surface2, shape))
        }
        content()
    }
}

private class OffsetHolder {
    @Volatile
    var value: Offset = Offset.Zero
}

@Immutable
internal data class RavenOpticalBorderStops(val top: Color, val bottom: Color)

internal fun resolveOpticalBorderStops(
    colors: RavenExtendedColors,
    spec: RavenMaterialSpec,
    frosted: Boolean,
    darkTheme: Boolean,
    borderColor: Color,
    noBlurLook: Boolean = false,
): RavenOpticalBorderStops? {
    if (borderColor == Color.Transparent) return null
    if (!frosted) return RavenOpticalBorderStops(top = borderColor, bottom = borderColor)
    if (borderColor == colors.hairline) {
        val rimColor = if (darkTheme) RavenColors.OpticalRim else colors.inkPrimary
        val rimTop = if (noBlurLook) spec.noBlurRimTopAlpha else spec.rimTopAlpha
        return RavenOpticalBorderStops(top = rimColor.copy(alpha = rimTop), bottom = rimColor.copy(alpha = spec.rimBottomAlpha))
    }
    return RavenOpticalBorderStops(
        top = borderColor.copy(alpha = (borderColor.alpha + 0.14f).coerceAtMost(1f)),
        bottom = borderColor,
    )
}

private fun Modifier.opticalBorder(
    colors: RavenExtendedColors,
    shape: Shape,
    spec: RavenMaterialSpec,
    frosted: Boolean,
    darkTheme: Boolean,
    borderColor: Color,
    borderWidth: Dp,
    noBlurLook: Boolean = false,
): Modifier {
    if (borderWidth <= 0.dp) return this
    val stops = resolveOpticalBorderStops(colors, spec, frosted, darkTheme, borderColor, noBlurLook) ?: return this
    return if (stops.top == stops.bottom) {
        border(borderWidth, stops.top, shape)
    } else {
        val mid = stops.top.copy(alpha = (stops.bottom.alpha * 0.65f).coerceAtLeast(0.05f))
        border(
            width = borderWidth,
            brush = Brush.verticalGradient(0f to stops.top, 0.45f to mid, 0.80f to mid, 1f to stops.bottom),
            shape = shape,
        )
    }
}

/** Low-saturation ambient artwork glow with a capped opacity; disabled under reduced transparency or motion. */
@Composable
fun Modifier.ambientHeroGlow(
    tint: Color = LocalRavenColors.current.crimson,
    alpha: Float = 0.14f,
    pageIndex: Int = 0,
): Modifier {
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    return drawWithCache {
        val glowBrush = ambientHeroGlowBrush(size, tint, alpha, reduceTransparency, motionReduced, pageIndex)
        onDrawBehind { glowBrush?.let { drawRect(brush = it) } }
    }
}

internal fun ambientHeroGlowCenterXFraction(pageIndex: Int): Float =
    0.68f + ((pageIndex % 3 + 3) % 3 - 1) * 0.08f

internal fun ambientHeroGlowBrush(
    size: Size,
    tint: Color?,
    alpha: Float,
    reduceTransparency: Boolean,
    motionReduced: Boolean = false,
    pageIndex: Int = 0,
): Brush? {
    val clampedAlpha = RavenMotion.clampAmbientGlowAlpha(alpha)
    if (reduceTransparency || motionReduced || tint == null || clampedAlpha <= 0f) return null
    return Brush.radialGradient(
        colors = listOf(
            tint.copy(alpha = clampedAlpha),
            tint.copy(alpha = clampedAlpha * 0.35f),
            Color.Transparent,
        ),
        center = Offset(x = size.width * ambientHeroGlowCenterXFraction(pageIndex), y = size.height * 0.18f),
        radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.85f,
    )
}
