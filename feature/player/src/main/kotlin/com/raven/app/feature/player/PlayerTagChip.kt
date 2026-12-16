package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenDetailTag

@Composable
internal fun PlayerTagChip(
    tagDisplay: PlayerTagDisplay,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    RavenDetailTag(
        tag = tagDisplay.tag,
        label = tagDisplay.displayLabel,
        onClick = onClick,
        onLongClick = onLongClick,
        selected = tagDisplay.isSubscribed,
    )
}
