package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.MediaItem

internal fun LazyListScope.stripChapterFooter(
    uiState: ReaderUiState,
    onRetryAppendChapter: () -> Unit,
    nextChapter: MediaItem?,
    colors: RavenExtendedColors,
) {
    if (uiState.isSerialComic) {
        item(key = "strip_serial_footer") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 28.dp, horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    uiState.isAppendingNextChapter || uiState.isChapterTransitionLoading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RavenCircularProgress(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.crimson,
                            )
                            Text(
                                text = "正在加载下一话…",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                    !uiState.appendNextChapterError.isNullOrBlank() -> {
                        RavenSecondaryButton(
                            text = "${uiState.appendNextChapterError} · 点此重试",
                            onClick = onRetryAppendChapter,
                            maxLines = Int.MAX_VALUE,
                        )
                    }
                    uiState.hasReachedFinalSerialChapter -> {
                        Text(
                            text = "已阅读至最新一话",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkTertiary,
                        )
                    }
                    nextChapter != null -> {
                        Text(
                            text = "继续上拉进入下一话：${nextChapter.title.ifBlank { "下一话" }}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.inkSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.StripPullHint(
    nextChapter: MediaItem?,
    chapterPull: StripChapterPullConnection,
    colors: RavenExtendedColors,
) {
    val pullHint by chapterPull.hint.collectAsStateWithLifecycle()
    if (nextChapter != null && pullHint != null) {
        RavenFrostedBox(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 16.dp),
            shape = RavenShapes.PillShape,
            borderColor = colors.rimHighlight,
        ) {
            val prefix = if (pullHint == StripChapterPullHint.RELEASE) "松开进入下一话" else "继续上拉进入下一话"
            Text(
                text = "$prefix：${nextChapter.title.ifBlank { "下一话" }}",
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}
