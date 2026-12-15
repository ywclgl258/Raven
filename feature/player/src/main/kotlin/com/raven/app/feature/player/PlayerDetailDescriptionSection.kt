package com.raven.app.feature.player

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenDetailDescription
import com.raven.app.core.designsystem.theme.RavenSpacing

internal fun LazyListScope.playerDetailDescription(
    uiState: PlayerUiState,
    onSeekTo: (Long) -> Unit,
    maxDurationForLinks: Long?,
) {
    val description = uiState.local.detail?.description?.trim().orEmpty()
    if (description.isBlank()) return
    item(key = "description_${uiState.mediaId}", contentType = "description") {
        RavenDetailDescription(
            description = rememberTimestampText(description, maxDurationForLinks, onSeekTo),
            modifier = Modifier.padding(horizontal = RavenSpacing.ScreenHorizontal),
        )
    }
}
