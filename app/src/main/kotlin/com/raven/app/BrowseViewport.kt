package com.raven.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrain
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController

private class BrowseViewport(var size: IntSize = IntSize.Zero)

private val BrowseViewportSaver = Saver<BrowseViewport, IntArray>(
    save = { intArrayOf(it.size.width, it.size.height) },
    restore = { BrowseViewport(IntSize(it[0], it[1])) },
)

/**
 * Clamps the browse list to the last measured viewport so Navigation's chrome reflow cannot
 * shift the saved scroll position. Declared as a [Modifier] extension and remembered, so a
 * recomposition reuses the same layout node instead of allocating a fresh one for the list root.
 */
@Composable
internal fun Modifier.rememberBrowseViewport(navController: NavHostController): Modifier {
    val entry = LocalLifecycleOwner.current
    val viewport = rememberSaveable(saver = BrowseViewportSaver) { BrowseViewport() }
    val clamp = remember(navController, entry, viewport) {
        Modifier.layout { measurable, constraints ->
            // Navigation chrome releases space as a detail opens. Growing the outgoing viewport
            // clamps the list's scroll position near the end before Navigation saves it.
            val current = navController.currentBackStackEntry === entry
            if (current) viewport.size = IntSize(constraints.maxWidth, constraints.maxHeight)
            val childConstraints = if (current || viewport.size == IntSize.Zero) {
                constraints
            } else {
                val width = viewport.size.width.coerceAtMost(constraints.maxWidth)
                val height = viewport.size.height.coerceAtMost(constraints.maxHeight)
                constraints.copy(
                    minWidth = constraints.minWidth.coerceAtMost(width),
                    maxWidth = width,
                    minHeight = constraints.minHeight.coerceAtMost(height),
                    maxHeight = height,
                )
            }
            val content = measurable.measure(childConstraints)
            val size = constraints.constrain(IntSize(content.width, content.height))
            layout(size.width, size.height) {
                content.placeRelative(0, 0)
            }
        }
    }
    return then(clamp)
}
