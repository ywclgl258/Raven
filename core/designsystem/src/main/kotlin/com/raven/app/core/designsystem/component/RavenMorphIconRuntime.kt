package com.raven.app.core.designsystem.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import com.raven.app.core.designsystem.motion.MorphIconEngine
import com.raven.app.core.designsystem.motion.MorphPlan
import com.raven.app.core.designsystem.motion.MorphSpring
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphGlyph

internal fun boundedMorphTint(start: Color, target: Color, progress: Float): Color {
    val bounded = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 1f
    return lerp(start, target, bounded)
}

// Only source geometry is shared. Each mounted icon owns its paths and writable frame buffers.
internal class GlyphGeometry(glyph: RavenMorphGlyph) {
    val strokes = MorphIconEngine.resampleGlyph(glyph)
    val restingPlan by lazy { MorphIconEngine.buildPlan(strokes, strokes) }
}

internal object GlyphGeometryCache : android.util.LruCache<RavenMorphGlyph, GlyphGeometry>(64) {
    override fun create(key: RavenMorphGlyph) = GlyphGeometry(key)
}

internal class MorphIconRuntimeState(
    initialGlyph: RavenMorphGlyph,
    preset: MorphSpringPreset,
    initialTint: Color,
    initialTargetTint: Color?,
) {
    var targetGlyph: RavenMorphGlyph = initialGlyph
    var startTint: Color = initialTint
    var targetTint: Color? = initialTargetTint
    var plan: MorphPlan = GlyphGeometryCache.get(initialGlyph).restingPlan
    var buffers: MutableList<FloatArray> = plan.allocateBuffers().toMutableList()
    var paths: MutableList<Path> = MutableList(plan.pairs.size) { Path() }
    val spring: MorphSpring = MorphSpring(preset)
    var frameTick by mutableFloatStateOf(0f)

    /** Composition-visible flag for the High frame-rate vote; flips only at morph start and settle. */
    var morphing by mutableStateOf(false)

    init {
        spring.snapTo(1f)
        MorphIconEngine.interpolatePlan(plan, 1f, buffers)
    }

    fun ensureCapacity(newPlan: MorphPlan) {
        val needed = newPlan.pairs.size
        while (buffers.size < needed) {
            buffers.add(FloatArray(newPlan.pairs[buffers.size].sampleCount * 2))
            paths.add(Path())
        }
        for (i in 0 until needed) {
            val reqFloats = newPlan.pairs[i].sampleCount * 2
            if (buffers[i].size != reqFloats) {
                buffers[i] = FloatArray(reqFloats)
            }
        }
    }
}
