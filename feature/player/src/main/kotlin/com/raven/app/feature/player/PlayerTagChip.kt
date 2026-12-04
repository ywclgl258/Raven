package com.raven.app.feature.player

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.icon.RavenIcons

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayerTagChip(
    tagDisplay: PlayerTagDisplay,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    RavenCompactTagPill(
        label = tagDisplay.displayLabel,
        onClick = onClick,
        onLongClick = onLongClick,
        selected = tagDisplay.isSubscribed,
        leadingIcon = RavenIcons.Filled.NotificationsActive.takeIf { tagDisplay.isSubscribed },
    )
}
