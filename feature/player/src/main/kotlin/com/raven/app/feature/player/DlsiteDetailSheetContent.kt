package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

/** 抓取失败时的兜底面板：展示封面与浏览器打开入口。 */
@Composable
internal fun DlsiteErrorPane(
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
                modifier = Modifier.size(120.dp).clip(RavenShapes.ControlShape),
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

/** DLsite 详情主体：概览、版本价格、标签、样例图、作品内容、曲目与评论。 */
@Composable
internal fun DlsiteDetailContent(detail: DlsiteWorkDetail, fallbackCoverUrl: String) {
    val uriHandler = LocalUriHandler.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 620.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DlsiteHero(detail = detail, fallbackCoverUrl = fallbackCoverUrl)
        DlsiteStatsRow(detail)
        if (detail.editions.isNotEmpty()) {
            DlsiteEditionsRow(detail.editions)
        }
        DlsiteMetaChips(detail)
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
        Spacer(modifier = Modifier.height(8.dp))
    }
}
