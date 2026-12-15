package com.raven.app.feature.reader

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.PageBookmark

@Composable
internal fun ReaderBookmarkList(
    currentPage: Int,
    bookmarks: List<PageBookmark>,
    onToggleCurrentPageBookmark: () -> Unit,
    onJumpToBookmark: (PageBookmark) -> Unit,
    onDeleteBookmark: (String) -> Unit,
) {
    val colors = LocalRavenColors.current

    if (bookmarks.isEmpty()) {
        RavenEmptyState(
            title = "暂无页码书签",
            message = "轻点阅读器右上角的书签图标，即可记录当前页码与滚动位置。",
            icon = RavenIcons.Outlined.BookmarkBorder,
            actionLabel = "添加第 $currentPage 页书签",
            onActionClick = onToggleCurrentPageBookmark,
        )
    } else {
        RavenGroupedSection(modifier = Modifier.testTag(ReaderTestTags.READER_BOOKMARKS_SHEET)) {
            bookmarks.forEachIndexed { index, bookmark ->
                if (index > 0) RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "第 ${bookmark.page} 页",
                    subtitle = bookmark.note.takeIf(String::isNotBlank)
                        ?: if (bookmark.page == currentPage) "当前所在页" else null,
                    icon = RavenIcons.Filled.Bookmark,
                    iconTint = if (bookmark.page == currentPage) colors.crimson else colors.inkPrimary,
                    onClick = { onJumpToBookmark(bookmark) },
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
