package com.raven.app.feature.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularSmallTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.storage.LocalBook
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.LocalSelectionBadge(
    onRemoveClick: () -> Unit,
    selected: Boolean?,
) {
    val colors = LocalRavenColors.current
    if (selected != null) {
        SelectCheckBadge(
            selected = selected,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp),
        )
    } else {
        RavenIconButton(
            icon = RavenIcons.Outlined.MoreVert,
            contentDescription = "更多操作",
            onClick = onRemoveClick,
            modifier = Modifier.align(Alignment.TopEnd),
            containerColor = colors.badgeBackdrop,
            tint = colors.inkPrimary,
            iconSize = 16.dp,
            visualSize = 30.dp,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LocalBookCover(
    book: LocalBook,
    coverUrl: String,
    onRemoveClick: () -> Unit,
    selected: Boolean?,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(if (book.kind == MediaKind.VIDEO) 16f / 10f else 0.78f)
            .background(colors.surface2),
    ) {
        if (coverUrl.isNotBlank()) {
            RavenImage(
                url = coverUrl,
                siteId = SiteId.LOCAL,
                contentDescription = book.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = when (book.kind) {
                    MediaKind.VIDEO -> RavenIcons.Outlined.Movie
                    MediaKind.NOVEL -> RavenIcons.Outlined.MenuBook
                    else -> RavenIcons.Outlined.PhotoLibrary
                },
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(28.dp),
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .clip(RavenShapes.BadgeShape)
                .background(colors.badgeBackdrop)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                text = when (book.kind) {
                    MediaKind.VIDEO -> "视频"
                    MediaKind.NOVEL -> "${book.files.size} 章"
                    else -> "${book.files.size}P"
                },
                style = RavenTabularSmallTextStyle,
                color = colors.inkPrimary,
            )
        }

        LocalSelectionBadge(onRemoveClick, selected)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LocalBookGridCard(
    book: LocalBook,
    coverUrl: String,
    onClick: () -> Unit,
    onRemoveClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current

    Column(
        modifier = modifier
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(
                width = if (selected == true) 1.5.dp else 0.5.dp,
                color = if (selected == true) colors.crimson else colors.hairline,
                shape = RavenShapes.CardShape,
            )
            .ravenSpringPress()
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .testTag("local_book_card_${book.id}"),
    ) {
        LocalBookCover(book, coverUrl, onRemoveClick, selected)

        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = RavenFormatters.formatByteSize(book.bytes),
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }
    }
}
