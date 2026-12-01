package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.TimeBookmark

internal fun LazyListScope.playerDetailBookmarks(
    uiState: PlayerUiState,
    onOpenAddBookmark: () -> Unit,
    onJumpBookmark: (TimeBookmark) -> Unit,
    onEditBookmark: (TimeBookmark) -> Unit,
    onDeleteBookmark: (TimeBookmark) -> Unit,
    colors: RavenExtendedColors,
) {
    item(key = "time_bookmarks_section") {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "时间书签 (${uiState.timeBookmarks.size})",
                    style = MaterialTheme.typography.titleMedium.tabular(),
                    color = colors.inkPrimary,
                )
                RavenTextButton(
                    text = "记录当前进度",
                    onClick = onOpenAddBookmark,
                    modifier = Modifier.testTag(PlayerTestTags.PLAYER_ADD_BOOKMARK_BUTTON),
                    size = RavenButtonSize.Small,
                    leadingIcon = RavenIcons.Outlined.Add,
                )
            }

            if (uiState.timeBookmarks.isEmpty()) {
                Text(
                    text = "暂无时间书签，可在播放时快速标记精彩节点",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkTertiary,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            } else {
                RavenGroupedSection(modifier = Modifier.padding(horizontal = 16.dp)) {
                    uiState.timeBookmarks.forEachIndexed { index, bookmark ->
                        if (index > 0) RavenGroupedDivider()
                        TimeBookmarkRow(
                            bookmark = bookmark,
                            onJump = { onJumpBookmark(bookmark) },
                            onEdit = { onEditBookmark(bookmark) },
                            onDelete = { onDeleteBookmark(bookmark) },
                        )
                    }
                }
            }
        }
    }
}
