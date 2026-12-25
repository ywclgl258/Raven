package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDetailAuthors
import com.raven.app.core.designsystem.component.RavenDetailTitle
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.AuthorRef

internal fun LazyListScope.playerDetailMetadata(
    uiState: PlayerUiState,
    onAuthorClick: (AuthorRef) -> Unit,
    colors: RavenExtendedColors,
    onAuthorLongClick: (AuthorRef) -> Unit = {},
) {
    item(key = "header_meta", contentType = "header_meta") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = RavenSpacing.ScreenHorizontal,
                    end = RavenSpacing.ScreenHorizontal,
                    top = if (uiState.queue != null) 0.dp else RavenSpacing.GridRow,
                ),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        ) {
            RavenDetailTitle(uiState.title.ifBlank { "加载中…" })
            if (uiState.fromAccountWatchLater) {
                Text(
                    text = stringResource(R.string.player_account_watch_later_origin, uiState.local.siteDisplayName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            RavenDetailAuthors(uiState.authors, onClick = onAuthorClick, onLongClick = onAuthorLongClick)
            VideoMetadataStrip(uiState = uiState)
        }
    }
}
