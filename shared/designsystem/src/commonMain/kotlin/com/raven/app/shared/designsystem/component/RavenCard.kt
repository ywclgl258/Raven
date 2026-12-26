package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing

/** Opaque content-layer surface tiers per HarmonyOS v5.0 (`DESIGN_GUIDE.md` §7). */
enum class RavenSurfaceTier {
    SURFACE_1,
    SURFACE_2,
    SURFACE_3,
}

/**
 * Canonical opaque content-layer card (`16dp` radius). Content cards MUST NOT use glass blur
 * or brand-blue backgrounds.
 */
@Composable
fun RavenSurfaceCard(
    modifier: Modifier = Modifier,
    tier: RavenSurfaceTier = RavenSurfaceTier.SURFACE_1,
    bordered: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val containerColor = when (tier) {
        RavenSurfaceTier.SURFACE_1 -> colors.surface1
        RavenSurfaceTier.SURFACE_2 -> colors.surface2
        RavenSurfaceTier.SURFACE_3 -> colors.surface3
    }
    Surface(
        shape = RavenShapes.CardShape,
        color = containerColor,
        border = if (bordered) BorderStroke(1.dp, colors.hairline) else null,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(RavenSpacing.GridRow),
            content = content,
        )
    }
}
