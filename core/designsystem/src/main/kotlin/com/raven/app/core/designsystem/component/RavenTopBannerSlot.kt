package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Candidate notice for [RavenTopBannerSlot]. Lower [priority] values win when multiple notices
 * qualify at the same time (e.g., `0` for restore anchor, `1` for site-switch hint).
 */
data class RavenTopBannerItem(
    val key: String,
    val priority: Int,
    val content: @Composable () -> Unit,
)

/** Selects at most one top banner with the highest priority (lowest [RavenTopBannerItem.priority]). */
fun selectTopBanner(items: List<RavenTopBannerItem>): RavenTopBannerItem? =
    items.minByOrNull { it.priority }

/**
 * Enforces the v3.2 feed top-notice budget (`<= 1` system banner visible simultaneously).
 */
@Composable
fun RavenTopBannerSlot(
    items: List<RavenTopBannerItem>,
    modifier: Modifier = Modifier,
) {
    val active = selectTopBanner(items) ?: return
    androidx.compose.runtime.key(active.key) {
        Box(modifier = modifier.fillMaxWidth()) {
            active.content()
        }
    }
}
