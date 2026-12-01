package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle

@Composable
internal fun RowScope.ResumeReadingLabels(
    workTitle: String,
    chapterTitle: String?,
    pageLabel: String,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RavenStatusPill(
            text = "继续阅读 · 第 $pageLabel 页",
            tone = RavenStatusTone.ACCENT,
        )
        Text(
            text = workTitle,
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
            maxLines = if (chapterTitle == null) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (chapterTitle != null) {
            Text(
                text = chapterTitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Compact top Resume Card shown on Comic & Photo Home when an unfinished book exists.
 */
@Composable
internal fun CompactResumeReadingCard(
    progress: ReadingProgress,
    onResumeClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val pageLabel = RavenFormatters.formatPageProgress(progress.currentPage, progress.totalPages)
    val workTitle = progress.workTitle
    val chapterTitle = progress.title.takeIf {
        (progress.seriesId != null || progress.workId != progress.mediaId) &&
            it.isNotBlank() && it != workTitle
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onResumeClick)
            .testTag("home_resume_reading_card"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(54.dp)
                    .height(72.dp)
                    .clip(RavenShapes.ControlShape)
                    .background(colors.surface2)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
            ) {
                RavenImage(
                    url = progress.coverUrl,
                    siteId = progress.siteId,
                    contentDescription = workTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }

            ResumeReadingLabels(workTitle, chapterTitle, pageLabel)

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.primaryCtaContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = RavenIcons.Filled.PlayArrow,
                    contentDescription = "继续阅读",
                    tint = colors.primaryCtaInk,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        RavenCrimsonProgressBar(
            fraction = progress.progressFraction,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
