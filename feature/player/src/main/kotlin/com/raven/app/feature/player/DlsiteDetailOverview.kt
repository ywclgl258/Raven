package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RAVEN_DEFAULT_COLLAPSED_TAG_COUNT
import com.raven.app.core.designsystem.component.RavenCollapsibleTagSection
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenTag
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.tabular

/** 概览头部：封面 + 标题 + 社团 + 系列。 */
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
                modifier = Modifier
                    .size(104.dp)
                    .clip(RavenShapes.CardShape)
                    .border(0.5.dp, colors.hairline, RavenShapes.CardShape),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = detail.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.inkPrimary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            detail.circle?.let { circle ->
                Text(
                    text = listOfNotNull(circle, detail.circleFollowers?.let { "$it 关注" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.crimsonText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            detail.seriesName?.let { series ->
                Text(
                    text = "系列 · $series",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** App Store 风格等宽 KPI 指标栏：销量 / 评分 / 收藏 / 评论。 */
@Composable
internal fun DlsiteStatsRow(detail: DlsiteWorkDetail) {
    val colors = LocalRavenColors.current
    val metrics = buildList {
        detail.salesCount?.let { add("销量" to it) }
        detail.rating?.let { rating ->
            val sub = detail.ratingCount?.let { "评分 ($it)" } ?: "评分"
            add(sub to "★ $rating")
        }
        detail.favoritesCount?.let { add("收藏" to it) }
        detail.reviewCount?.let { add("评论" to it) }
    }
    if (metrics.isEmpty()) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .ravenCardSurface(shape = RavenShapes.CardShape)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        metrics.forEachIndexed { index, (label, value) ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .width(0.5.dp)
                        .height(28.dp)
                        .background(colors.hairline),
                )
            }
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    fontWeight = FontWeight.SemiBold,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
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

/** 作品信息键值对分组：发售日 / 年龄 / 形式 / 格式 / 容量 / 语言 / 制作人员。 */
@Composable
internal fun DlsiteMetaSection(detail: DlsiteWorkDetail) {
    val rows = buildList {
        detail.releaseDate?.let { add("发售日" to it) }
        detail.ageRating?.let { add("年龄指定" to it) }
        detail.workFormats?.let { add("作品形式" to it) }
        detail.fileFormats?.let { add("文件格式" to it) }
        detail.fileSize?.let { add("文件容量" to it) }
        detail.languages.takeIf { it.isNotEmpty() }?.let { add("支持语言" to it.joinToString(" / ")) }
        detail.creators.forEach { creator -> add(creator.role to creator.name) }
    }
    if (rows.isEmpty()) return

    RavenGroupedSection(title = "作品信息") {
        rows.forEachIndexed { index, (label, value) ->
            if (index > 0) RavenGroupedDivider()
            RavenGroupedRow(title = label, value = value)
        }
    }
}

@Composable
internal fun DlsiteGenres(genres: List<String>) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "标签",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
        )
        RavenCollapsibleTagSection(
            tags = genres,
            title = "",
            collapsedLimit = RAVEN_DEFAULT_COLLAPSED_TAG_COUNT,
            horizontalPadding = 0.dp,
            key = { it },
        ) { genre ->
            RavenTag(label = genre)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DlsiteChipRow(labels: List<String>, accent: Boolean = false) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
        style = MaterialTheme.typography.labelSmall.tabular(),
        color = if (accent) colors.crimsonText else colors.inkSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RavenShapes.SmallShape)
            .background(if (accent) colors.crimson.copy(alpha = 0.14f) else colors.surface2)
            .border(
                width = 0.5.dp,
                color = if (accent) colors.crimson.copy(alpha = 0.30f) else colors.hairline,
                shape = RavenShapes.SmallShape,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
