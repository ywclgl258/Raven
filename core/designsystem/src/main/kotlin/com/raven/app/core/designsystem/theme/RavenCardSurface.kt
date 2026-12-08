package com.raven.app.core.designsystem.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared opaque card surface: clip + [surface1][RavenExtendedColors.surface1] fill + crisp
 * `0.5dp` hairline rim. This is the single source of truth for the neutral grouped-card look
 * used across lists, rows, and skeleton placeholders.
 *
 * Prefer this over hand-written `clip(...).background(...).border(...)` chains so the radius,
 * fill, and rim stay consistent. For frosted/optical material use [ravenFrostedSurface].
 */
@Composable
fun Modifier.ravenCardSurface(
    shape: Shape = RavenShapes.CardShape,
    container: Color = LocalRavenColors.current.surface1,
    borderColor: Color = LocalRavenColors.current.hairline,
    borderWidth: Dp = 0.5.dp,
): Modifier = clip(shape)
    .background(container, shape)
    .border(borderWidth, borderColor, shape)
