package com.raven.app.feature.reader

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.GalleryDetail

@Composable
internal fun OriginalArchiveDownloadAction(detail: GalleryDetail?) {
    if (detail?.item?.siteId?.isLive != true) return
    val url = detail.archiveDownloadUrl?.takeIf(UrlSanitizer::isHttpsUrl) ?: return
    val galleryHost = UrlSanitizer.extractHost(detail.item.url) ?: return
    if (UrlSanitizer.extractHost(url) != galleryHost) return
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val failure = stringResource(R.string.reader_archive_browser_unavailable)
    RavenGroupedSection {
        RavenGroupedRow(
            title = stringResource(R.string.reader_open_original_archive),
            subtitle = stringResource(R.string.reader_open_original_archive_note),
            icon = RavenIcons.AutoMirrored.OpenInNew,
            showChevron = true,
            onClick = {
                try {
                    uriHandler.openUri(url)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
                }
            },
            modifier = Modifier.testTag("gallery_original_archive"),
        )
    }
}
