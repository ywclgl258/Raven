package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSectionHeader
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.PageBookmark

@Composable
internal fun PageBookmarksSection(
    bookmarks: List<PageBookmark>,
    onJumpToPage: (Int) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RavenSectionHeader(
            title = "页码书签",
            subtitle = "${bookmarks.size} 条 · 点击跳转",
        )
        RavenGroupedSection(
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            bookmarks.forEachIndexed { index, bookmark ->
                if (index > 0) RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "第 ${bookmark.page} 页",
                    subtitle = bookmark.note.takeIf(String::isNotBlank)
                        ?: if (bookmark.totalPages > 0) "共 ${bookmark.totalPages} 页" else null,
                    icon = RavenIcons.Filled.Bookmark,
                    iconTint = colors.crimson,
                    onClick = { onJumpToPage(bookmark.page) },
                    trailingContent = {
                        RavenIconButton(
                            onClick = { onDeleteBookmark(bookmark.id) },
                            contentDescription = "删除书签",
                        ) {
                            Icon(
                                imageVector = RavenIcons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AuthorActionBottomSheet(
    author: AuthorRef,
    onDismiss: () -> Unit,
    onCopyAuthorName: () -> Unit,
    onSearchAuthor: (crossSite: Boolean) -> Unit,
) {
    val displayName = authorClipboardText(author)
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = displayName.ifBlank { "作者" },
        subtitle = author.role.takeIf { it.isNotBlank() } ?: "作者操作",
        modifier = Modifier.testTag("gallery_author_action_sheet"),
    ) {
        RavenGroupedSection {
            RavenGroupedRow(
                title = "复制作者名",
                subtitle = "复制「$displayName」到剪贴板",
                icon = RavenIcons.Outlined.ContentCopy,
                enabled = displayName.isNotBlank(),
                onClick = onCopyAuthorName,
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "本站搜索作者",
                subtitle = "在当前搜索站点查找该作者作品",
                icon = RavenIcons.Outlined.Search,
                showChevron = true,
                onClick = { onSearchAuthor(false) },
            )
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "跨站搜索作者",
                subtitle = "在全部可搜索站点中查找该作者作品",
                icon = RavenIcons.Outlined.TravelExplore,
                showChevron = true,
                onClick = { onSearchAuthor(true) },
            )
        }
    }
}
