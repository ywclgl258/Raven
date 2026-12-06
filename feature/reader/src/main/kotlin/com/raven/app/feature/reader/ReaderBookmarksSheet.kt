package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.PageBookmark

@Composable
internal fun ReaderBookmarkToggle(isCurrentPageBookmarked: Boolean, onToggleCurrentPageBookmark: () -> Unit) {
    val colors = LocalRavenColors.current
    RavenTextButton(
        text = if (isCurrentPageBookmarked) "取消本页" else "添加本页",
        onClick = onToggleCurrentPageBookmark,
        size = RavenButtonSize.Small,
        tone = RavenTextButtonTone.Neutral,
    ) {
        RavenMorphIcon(
            glyph = if (isCurrentPageBookmarked) RavenMorphIcons.BookmarkFilled else RavenMorphIcons.BookmarkOutline,
            contentDescription = null,
            tint = colors.crimson,
            size = 18.dp,
            springPreset = MorphSpringPreset.SNAPPY,
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = if (isCurrentPageBookmarked) "取消本页" else "添加本页",
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkPrimary,
        )
    }
}

/**
 * Page Bookmarks quick jump & management [RavenBottomSheet].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderBookmarksSheet(
    currentPage: Int,
    isCurrentPageBookmarked: Boolean,
    bookmarks: List<PageBookmark>,
    onToggleCurrentPageBookmark: () -> Unit,
    onJumpToBookmark: (PageBookmark) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "页码书签",
        subtitle = "当前位于第 $currentPage 页",
        trailingAction = {
            ReaderBookmarkToggle(isCurrentPageBookmarked, onToggleCurrentPageBookmark)
        },
        modifier = Modifier.testTag(ReaderTestTags.READER_BOOKMARKS_SHEET),
    ) {
        if (bookmarks.isEmpty()) {
            RavenEmptyState(
                title = "暂无页码书签",
                message = "点击右上角「添加本页」可随时记录当前阅读页码与滚动位置。",
                icon = RavenIcons.Outlined.BookmarkBorder,
                actionLabel = "添加第 $currentPage 页书签",
                onActionClick = onToggleCurrentPageBookmark,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RavenGroupedSection {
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
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}
