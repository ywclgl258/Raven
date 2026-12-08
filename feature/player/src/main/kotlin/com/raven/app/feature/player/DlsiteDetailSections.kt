package com.raven.app.feature.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.theme.LocalRavenColors

/** 样例图横向画廊，点击打开 DLsite 作品页查看大图。 */
@Composable
internal fun DlsiteSampleGallery(images: List<String>, onOpen: () -> Unit) {
    Text(
        text = "样例图（${images.size}）",
        style = MaterialTheme.typography.labelLarge,
        color = LocalRavenColors.current.inkSecondary,
    )
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        items(items = images, key = { it }) { url ->
            RavenImage(
                url = url,
                contentDescription = "样例图",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 200.dp, height = 130.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpen),
            )
        }
    }
}

/** 作品内容分节（注意事項 / ストーリー / ポイント / キャラ紹介 / クレジット ...），保留换行。 */
@Composable
internal fun DlsiteContentSections(sections: List<DlsiteContentSection>) {
    val colors = LocalRavenColors.current
    sections.forEach { section ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            section.title?.let { title ->
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.inkPrimary,
                )
            }
            section.paragraphs.forEach { paragraph ->
                Text(
                    text = paragraph,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                )
            }
        }
    }
}

/** 完整曲目列表（含时长）。 */
@Composable
internal fun DlsiteTrackList(tracks: List<DlsiteTrack>) {
    if (tracks.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "曲目列表（${tracks.size}）",
            style = MaterialTheme.typography.labelLarge,
            color = LocalRavenColors.current.inkSecondary,
        )
        RavenGroupedSection {
            tracks.forEachIndexed { index, track ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedRow(title = track.title, value = track.time)
            }
        }
    }
}
