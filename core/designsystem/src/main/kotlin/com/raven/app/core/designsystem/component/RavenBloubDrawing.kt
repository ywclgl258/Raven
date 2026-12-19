package com.raven.app.core.designsystem.component

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.BloubMood
import com.raven.app.core.designsystem.motion.BloubSilhouettes
import com.raven.app.core.designsystem.motion.blendSilhouettes
import com.raven.app.core.designsystem.motion.computeOrbitArcs
import com.raven.app.core.designsystem.motion.computeSpiralParticles
import com.raven.app.core.designsystem.motion.loopNoise
import com.raven.app.core.designsystem.motion.projectSilhouettePoints
import com.raven.app.core.designsystem.motion.writeCatmullRomClosedPath
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import kotlin.math.sin

internal fun Modifier.drawBloubPresence(
    motion: BloubMotion,
    colors: RavenExtendedColors,
    resolvedAccent: Color,
    motionReduced: Boolean,
): Modifier = drawWithCache {
    val centerX = this.size.width * 0.5f
    val centerY = this.size.height * 0.5f
    val baseRadius = this.size.minDimension * 0.34f
    val haloBrush = presenceHalo(motion.currentMood, colors, resolvedAccent, Offset(centerX, centerY), baseRadius)
    val bodyFillBrush = Brush.radialGradient(
        colors = listOf(colors.surface3, colors.surface2, colors.surface1),
        center = Offset(centerX - baseRadius * 0.24f, centerY - baseRadius * 0.28f),
        radius = baseRadius * 1.55f,
    )
    val bodyRimBrush = Brush.verticalGradient(
        colors = listOf(colors.lightRimTop, colors.lightRimBottom),
        startY = centerY - baseRadius,
        endY = centerY + baseRadius,
    )
    val bodyStroke = Stroke(width = 1.1.dp.toPx())
    val orbitBaseStrokePx = 1.6.dp.toPx()

    onDrawBehind {
        val t = if (motionReduced) STATIC_TIME_SEC else motion.frameTimeSec.floatValue
        val targetSilhouette = BloubSilhouettes.forMood(motion.currentMood)
        blendSilhouettes(
            a = motion.fromSilhouette,
            b = targetSilhouette,
            t = motion.morphProgress.value,
            out = motion.blendedSilhouette,
        )

        // Apply living idle breathing and interactive squash-and-stretch
        val breath = if (motionReduced) 0f else loopNoise(t, period = 3.6f, seed = 0.7f)
        val bounce = motion.tapSquash.value.coerceIn(0f, 1f)
        val moodPulse = when (motion.currentMood) {
            BloubMood.SUCCESS -> if (motionReduced) 0f else sin(t * 5.2f) * 0.03f
            BloubMood.ERROR -> if (motionReduced) 0f else loopNoise(t, period = 1.6f, seed = 4.2f) * 0.025f
            else -> 0f
        }
        val effectiveSx = motion.blendedSilhouette.sx * (1f + breath * 0.025f + bounce * 0.14f)
        val effectiveSy = motion.blendedSilhouette.sy * (1f - breath * 0.025f - bounce * 0.11f + moodPulse)
        val savedSx = motion.blendedSilhouette.sx
        val savedSy = motion.blendedSilhouette.sy
        val savedCy = motion.blendedSilhouette.cy
        val effectiveCy = savedCy - bounce * 0.08f + moodPulse * 0.5f
        motion.blendedSilhouette.sx = effectiveSx
        motion.blendedSilhouette.sy = effectiveSy
        motion.blendedSilhouette.cy = effectiveCy

        // 1. Subtle obsidian accent halo (strictly capped <= 0.22f)
        drawCircle(
            brush = haloBrush,
            center = Offset(centerX, centerY),
            radius = baseRadius * 1.85f,
        )

        // 2. Depth-sorted back orbital rings
        val arcs = if (motion.currentMood == BloubMood.ORBIT || motion.currentMood == BloubMood.SEARCHING) {
            computeOrbitArcs(t = t, scale = baseRadius)
        } else {
            emptyList()
        }
        for (arc in arcs) {
            if (!arc.isFront) {
                drawOrbitArc(
                    arc = arc,
                    centerX = centerX,
                    centerY = centerY,
                    primaryColor = resolvedAccent,
                    secondaryColor = colors.lightRimTop,
                    baseStrokePx = orbitBaseStrokePx,
                    arcPath = motion.arcPath,
                )
            }
        }

        // 3. Catmull-Rom morphed HarmonyOS Dark glass body
        val projectedCount = projectSilhouettePoints(
            silhouette = motion.blendedSilhouette,
            centerX = centerX,
            centerY = centerY,
            baseRadius = baseRadius,
            outPoints = motion.pointsBuffer,
        )
        motion.blendedSilhouette.sx = savedSx
        motion.blendedSilhouette.sy = savedSy
        motion.blendedSilhouette.cy = savedCy

        if (projectedCount >= 3) {
            writeCatmullRomClosedPath(
                pointsXY = motion.pointsBuffer,
                pointCount = projectedCount,
                outPath = motion.bodyPath,
            )
            drawPath(path = motion.bodyPath, brush = bodyFillBrush)
            if (motion.currentMood == BloubMood.ERROR) {
                drawPath(path = motion.bodyPath, color = colors.error.copy(alpha = 0.12f))
            } else if (motion.currentMood == BloubMood.SUCCESS) {
                drawPath(path = motion.bodyPath, color = resolvedAccent.copy(alpha = 0.10f))
            }
            drawPath(
                path = motion.bodyPath,
                brush = bodyRimBrush,
                style = bodyStroke,
            )
        }

        val faceCenterX = centerX + motion.blendedSilhouette.cx * baseRadius
        val faceCenterY = centerY + effectiveCy * baseRadius

        // 3b. Sleek HarmonyOS Brand feather-crest flick at top-left crown
        drawFeatherCrest(
            centerX = faceCenterX,
            centerY = faceCenterY,
            baseRadius = baseRadius,
            sx = effectiveSx,
            sy = effectiveSy,
            bodyRotRad = motion.blendedSilhouette.rot,
            swayDeg = if (motionReduced) 0f else breath * 3.5f - bounce * 5.5f,
            crestColor = resolvedAccent,
            rimHighlightColor = colors.lightRimTop,
            crestPath = motion.crestPath,
        )

        // 4. Expressive Raven bean-eyes (豆豆眼) & mood/wink mouth
        drawBloubEyes(
            motion = motion,
            colors = colors,
            resolvedAccent = resolvedAccent,
            faceCenterX = faceCenterX,
            faceCenterY = faceCenterY,
            baseRadius = baseRadius,
            t = t,
            motionReduced = motionReduced,
        )

        // 5. Depth-sorted front orbital rings
        for (arc in arcs) {
            if (arc.isFront) {
                drawOrbitArc(
                    arc = arc,
                    centerX = centerX,
                    centerY = centerY,
                    primaryColor = resolvedAccent,
                    secondaryColor = colors.inkPrimary,
                    baseStrokePx = orbitBaseStrokePx,
                    arcPath = motion.arcPath,
                )
            }
        }

        // 6. Spiral vortex particles for SEARCHING mood
        if (motion.currentMood == BloubMood.SEARCHING) {
            val particles = computeSpiralParticles(t = t, scale = baseRadius * 1.08f, count = 9)
            for (particle in particles) {
                val particleColor = if (particle.index % 2 == 0) resolvedAccent else colors.inkPrimary
                drawCircle(
                    color = particleColor.copy(alpha = particle.alpha),
                    radius = particle.radius.coerceAtLeast(1.dp.toPx()),
                    center = Offset(centerX + particle.x, centerY + particle.y),
                )
            }
        }
    }
}

/** 4. Expressive Raven bean-eyes (豆豆眼) & mood/wink mouth。 */
private fun DrawScope.drawBloubEyes(
    motion: BloubMotion,
    colors: RavenExtendedColors,
    resolvedAccent: Color,
    faceCenterX: Float,
    faceCenterY: Float,
    baseRadius: Float,
    t: Float,
    motionReduced: Boolean,
) {
    drawBeanEyes(
        mood = motion.currentMood,
        t = t,
        motionReduced = motionReduced,
        winkAmount = motion.winkProgress.value.coerceIn(0f, 1f),
        geometry = BeanEyesGeometry(
            centerX = faceCenterX,
            centerY = faceCenterY,
            baseRadius = baseRadius,
            bodyRotRad = motion.blendedSilhouette.rot,
        ),
        palette = BeanEyesPalette(
            inkColor = colors.inkPrimary,
            accentColor = if (motion.currentMood == BloubMood.ERROR) colors.error else resolvedAccent,
            errorColor = colors.error,
        ),
        mouthPath = motion.mouthPath,
    )
}
private fun presenceHalo(
    mood: BloubMood,
    colors: RavenExtendedColors,
    accent: Color,
    center: Offset,
    radius: Float,
): Brush {
    val alpha = when (mood) {
        BloubMood.ERROR, BloubMood.ORBIT, BloubMood.SEARCHING -> 0.18f
        BloubMood.SUCCESS -> 0.20f
        else -> 0.14f
    }.coerceAtMost(MAX_HALO_ALPHA)
    val tint = if (mood == BloubMood.ERROR) colors.error else accent
    return Brush.radialGradient(
        colors = listOf(tint.copy(alpha = alpha), tint.copy(alpha = alpha * 0.32f), Color.Transparent),
        center = center,
        radius = radius * 1.85f,
    )
}
