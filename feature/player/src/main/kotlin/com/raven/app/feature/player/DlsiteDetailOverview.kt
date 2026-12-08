package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

/** 概览头部：封面 + 标题 + 社团/系列 + 评分摘要。 */
@Composable
internal fun DlsiteHero(detail: DlsiteWorkDetail, fallbackCoverUrl: String) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val coverUrl = detail.coverUrl ?: fallbackCoverUrl.takeIf { it.isNotBlank() }
        if (coverUrl != null) {
            RavenImage(
                url = coverUrl,
                contentDescription = detail.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 120.dp, height = 120.dp).clip(RavenShapes.ControlShape),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = detail.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.inkPrimary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            detail.circle?.let { circle ->
                Text(
                    text = listOfNotNull(circle, detail.circleFollowers?.let { "$it 关注" }).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.crimson,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            detail.seriesName?.let { series ->
                Text(
                    text = "系列 · $series",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val ratingLine = listOfNotNull(
                detail.rating?.let { "★ $it" },
                detail.ratingCount?.let { "($it)" },
                detail.reviewCount?.let { "$it 条评论" },
            ).joinToString(" ")
            if (ratingLine.isNotBlank()) {
                Text(
                    text = ratingLine,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkSecondary,
                )
            }
        }
    }
}

/** 统计胶囊：销量 / 收藏 / 评价。 */
@Composable
internal fun DlsiteStatsRow(detail: DlsiteWorkDetail) {
    val chips = buildList {
        detail.salesCount?.let { add("销量 $it") }
        detail.favoritesCount?.let { add("收藏 $it") }
        detail.rating?.let { rating -> add("评分 $rating${detail.ratingCount?.let { " ($it)" }.orEmpty()}") }
    }
    if (chips.isEmpty()) return
    DlsiteChipRow(chips)
}

/** 版本与价格胶囊。 */
@Composable
internal fun DlsiteEditionsRow(editions: List<DlsiteEdition>) {
    DlsiteChipRow(
        editions.map { edition ->
            listOfNotNull(edition.label.takeIf { it.isNotEmpty() }, edition.price.takeIf { it.isNotEmpty() })
                .joinToString(" ")
        },
        accent = true,
    )
}

/** 发售日 / 年龄 / 格式 / 容量 / 语言 / 制作人员等元信息。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DlsiteMetaChips(detail: DlsiteWorkDetail) {
    val facts = buildList {
        detail.releaseDate?.let { add("发售 $it") }
        detail.ageRating?.let { add(it) }
        detail.workFormats?.let { add(it) }
        detail.fileFormats?.let { add(it) }
        detail.fileSize?.let { add(it) }
        detail.languages.takeIf { it.isNotEmpty() }?.let { add(it.joinToString(" / ")) }
        detail.creators.forEach { creator -> add("${creator.role} ${creator.name}") }
    }
    if (facts.isEmpty()) return
    DlsiteChipRow(facts)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DlsiteGenres(genres: List<String>) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "标签",
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkSecondary,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            genres.forEach { genre -> DlsiteChip(genre) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DlsiteChipRow(labels: List<String>, accent: Boolean = false) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        labels.forEach { label -> DlsiteChip(label, accent = accent) }
    }
}

@Composable
internal fun DlsiteChip(label: String, accent: Boolean = false) {
    val colors = LocalRavenColors.current
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = if (accent) colors.crimson else colors.inkSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (accent) colors.crimson.copy(alpha = 0.12f) else colors.surface2)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}
