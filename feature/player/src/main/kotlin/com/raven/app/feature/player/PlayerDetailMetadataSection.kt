@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.crossSiteWorkQuery
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.AuthorRef

internal fun LazyListScope.playerDetailMetadata(
    uiState: PlayerUiState,
    onAuthorClick: (AuthorRef) -> Unit,
    onCrossSiteWorkSearch: (String) -> Unit,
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

            VideoMetadataStrip(uiState = uiState)

            val crossSiteQuery = crossSiteWorkQuery(uiState.title.takeUnless { it == uiState.mediaId }.orEmpty())
                .ifBlank { uiState.authors.firstOrNull()?.name?.trim().orEmpty() }
            if (!uiState.isLoadingDetail && crossSiteQuery.isNotBlank()) {
                RavenTextButton(
                    text = "跨站找同作",
                    onClick = { onCrossSiteWorkSearch(crossSiteQuery) },
                    leadingIcon = RavenIcons.Outlined.Search,
                    size = RavenButtonSize.Small,
                )
            }

            if (uiState.authors.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    uiState.authors.forEach { author ->
                        Row(
                            modifier = Modifier
                                .clip(RavenShapes.PillShape)
                                .background(colors.surface1)
                                .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                                .ravenSpringPress()
                                .clickable(role = Role.Button) { onAuthorClick(author) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = RavenIcons.Outlined.Person,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = author.name,
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
