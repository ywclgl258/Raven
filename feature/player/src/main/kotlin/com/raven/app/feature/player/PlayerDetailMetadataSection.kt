@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.AuthorRef

internal fun LazyListScope.playerDetailMetadata(
    uiState: PlayerUiState,
    onAuthorClick: (AuthorRef) -> Unit,
    colors: RavenExtendedColors,
) {
    item(key = "header_meta") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = if (uiState.queue != null) 0.dp else 14.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = uiState.title.ifBlank { "加载中…" },
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            if (uiState.fromAccountWatchLater) {
                Text(
                    text = stringResource(R.string.player_account_watch_later_origin, uiState.local.siteDisplayName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
            VideoMetadataStrip(uiState = uiState)

            if (uiState.authors.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    uiState.authors.forEach { author ->
                        RavenCompactTagPill(
                            label = author.name,
                            leadingIcon = RavenIcons.Outlined.Person,
                            onClick = { onAuthorClick(author) },
                        )
                    }
                }
            }
        }
    }
}
