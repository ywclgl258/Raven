@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSheetDetent
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioPlaybackController
import org.koin.compose.koinInject

/**
 * DLsite 作品详情弹层：按当前音声作品的 RJ/BJ/VJ 编号实时抓取 DLsite 商品页，
 * 展示社团、CV、发售日、年龄指定、系列、作品形式、容量、标签、评分与简介，并提供浏览器打开入口。
 */
@Composable
fun DlsiteDetailSheet(
    productCode: String,
    onDismiss: () -> Unit,
) {
    val controller = koinInject<AudioPlaybackController>()
    val client = koinInject<DlsiteDetailClient>()
    val uriHandler = LocalUriHandler.current
    val colors = LocalRavenColors.current
    val playback by controller.state.collectAsStateWithLifecycle()
    val result by produceState<DlsiteLoadState>(DlsiteLoadState.Loading, productCode) {
        value = try {
            DlsiteLoadState.Loaded(client.load(productCode))
        } catch (failure: DlsiteDetailException) {
            DlsiteLoadState.Failed(failure.message ?: "DLsite 详情加载失败")
        }
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        detent = RavenSheetDetent.Large,
        opaque = true,
        title = "DLsite 作品详情",
        subtitle = "$productCode · DLsite",
        trailingAction = {
            RavenIconButton(
                onClick = { uriHandler.openUri(DlsiteWorkIds.productUrl(productCode)) },
                contentDescription = "在浏览器打开 DLsite",
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.OpenInNew,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
    ) {
        when (val state = result) {
            DlsiteLoadState.Loading -> DlsiteLoadingPane()
            is DlsiteLoadState.Failed -> DlsiteErrorPane(
                message = state.message,
                fallbackCoverUrl = playback?.coverUrl.orEmpty(),
                fallbackTitle = playback?.title.orEmpty(),
                productCode = productCode,
            )
            is DlsiteLoadState.Loaded -> DlsiteDetailContent(
                detail = state.detail,
                fallbackCoverUrl = playback?.coverUrl.orEmpty(),
            )
        }
    }
}

private sealed interface DlsiteLoadState {
    data object Loading : DlsiteLoadState
    data class Loaded(val detail: DlsiteWorkDetail) : DlsiteLoadState
    data class Failed(val message: String) : DlsiteLoadState
}

@Composable
private fun DlsiteLoadingPane() {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
        contentAlignment = Alignment.Center,
    ) {
        RavenCircularProgress(color = LocalRavenColors.current.crimson)
    }
}

/** 抓取失败时的兜底面板：展示封面与浏览器打开入口。 */
@Composable
private fun DlsiteErrorPane(
    message: String,
    fallbackCoverUrl: String,
    fallbackTitle: String,
    productCode: String,
) {
    val colors = LocalRavenColors.current
    val uriHandler = LocalUriHandler.current
    val productUrl = DlsiteWorkIds.productUrl(productCode)
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (fallbackCoverUrl.isNotBlank()) {
            RavenImage(
                url = fallbackCoverUrl,
                contentDescription = fallbackTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(120.dp).clip(RavenShapes.CardShape),
            )
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
        )
        Text(
            text = productUrl,
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        RavenSecondaryButton(
            text = "在浏览器打开 DLsite",
            onClick = { uriHandler.openUri(productUrl) },
            variant = RavenSecondaryButtonVariant.Surface2,
            leadingIcon = RavenIcons.AutoMirrored.OpenInNew,
        )
    }
}

/** DLsite 详情主体：概览、KPI 指标栏、版本价格、作品信息、标签、样例图、作品内容与曲目。 */
@Composable
private fun DlsiteDetailContent(detail: DlsiteWorkDetail, fallbackCoverUrl: String) {
    val uriHandler = LocalUriHandler.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        DlsiteHero(detail = detail, fallbackCoverUrl = fallbackCoverUrl)
        DlsiteStatsRow(detail)
        if (detail.editions.isNotEmpty()) {
            DlsiteEditionsRow(detail.editions)
        }
        DlsiteMetaSection(detail)
        if (detail.genres.isNotEmpty()) {
            DlsiteGenres(detail.genres)
        }
        if (detail.sampleImages.size > 1) {
            DlsiteSampleGallery(
                images = detail.sampleImages,
                onOpen = { uriHandler.openUri(detail.productUrl) },
            )
        }
        DlsiteContentSections(detail.sections)
        DlsiteTrackList(detail.tracks)
        RavenSecondaryButton(
            text = "在浏览器打开 DLsite",
            onClick = { uriHandler.openUri(detail.productUrl) },
            variant = RavenSecondaryButtonVariant.Surface2,
            leadingIcon = RavenIcons.AutoMirrored.OpenInNew,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(RavenSpacing.Item))
    }
}

/** 样例图横向画廊，点击打开 DLsite 作品页查看大图。 */
@Composable
private fun DlsiteSampleGallery(images: List<String>, onOpen: () -> Unit) {
    val colors = LocalRavenColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "样例图（${images.size}）",
            style = MaterialTheme.typography.titleSmall.tabular(),
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
        ) {
            items(items = images, key = { it }) { url ->
                RavenImage(
                    url = url,
                    contentDescription = "样例图",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 200.dp, height = 130.dp)
                        .clip(RavenShapes.ControlShape)
                        .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                        .clickable(onClick = onOpen),
                )
            }
        }
    }
}

/** 作品内容分节（注意事項 / ストーリー / ポイント / キャラ紹介 / クレジット ...），保留换行。 */
@Composable
private fun DlsiteContentSections(sections: List<DlsiteContentSection>) {
    val colors = LocalRavenColors.current
    sections.forEach { section ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            section.title?.let { title ->
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.inkPrimary,
                )
            }
            section.paragraphs.forEach { paragraph ->
                Text(
                    text = paragraph,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary,
                )
            }
        }
    }
}

/** 完整曲目列表（含时长）。 */
@Composable
private fun DlsiteTrackList(tracks: List<DlsiteTrack>) {
    if (tracks.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "曲目列表（${tracks.size}）",
            style = MaterialTheme.typography.titleSmall.tabular(),
            fontWeight = FontWeight.SemiBold,
            color = LocalRavenColors.current.inkPrimary,
        )
        RavenGroupedSection {
            tracks.forEachIndexed { index, track ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedRow(title = track.title, value = track.time)
            }
        }
    }
}
