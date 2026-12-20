package com.raven.app.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.ReadingProgress

@Composable
internal fun GalleryChapterTile(
    title: String,
    selected: Boolean,
    progress: ReadingProgress?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    downloaded: Boolean = false,
) {
    val colors = LocalRavenColors.current
    val container = if (selected) colors.crimson.copy(alpha = 0.16f) else colors.surface1
    val borderColor = if (selected) colors.crimson else colors.hairline
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag("gallery_chapter_tile")
            .semantics { this.selected = selected }
            .clip(RavenShapes.SmallShape)
            .background(container)
            .border(if (selected) 1.dp else 0.5.dp, borderColor, RavenShapes.SmallShape)
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = if (onLongClick != null) "查看单话详情" else null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (downloaded) {
            Icon(
                imageVector = RavenIcons.Filled.CloudDone,
                contentDescription = "已下载",
                tint = colors.success,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(13.dp),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) colors.crimson else colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            GalleryChapterProgress(progress, selected)
        }
    }
}

@Composable
private fun GalleryChapterProgress(progress: ReadingProgress?, selected: Boolean) {
    val colors = LocalRavenColors.current
    val progressLabel = chapterProgressLabel(progress) ?: return
    val completed = progress?.completed == true
    val markerColor = when {
        selected -> colors.crimson
        completed -> colors.success
        else -> colors.inkSecondary
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (completed) {
            Icon(
                imageVector = RavenIcons.Outlined.Check,
                contentDescription = null,
                tint = markerColor,
                modifier = Modifier.size(11.dp),
            )
        }
        Text(
            text = progressLabel,
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = markerColor,
        )
    }
}
