package com.raven.app.feature.reader

import android.content.ActivityNotFoundException
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.GalleryDetail
import kotlinx.coroutines.launch

@Composable
internal fun OriginalArchiveDownloadAction(detail: GalleryDetail?) {
    if (detail?.item?.siteId?.isLive != true) return
    val url = detail.archiveDownloadUrl?.takeIf(UrlSanitizer::isHttpsUrl) ?: return
    val galleryHost = UrlSanitizer.extractHost(detail.item.url) ?: return
    if (UrlSanitizer.extractHost(url) != galleryHost) return
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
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
                    scope.launch { snackbar.showSnackbar(failure) }
                } catch (_: IllegalArgumentException) {
                    scope.launch { snackbar.showSnackbar(failure) }
                }
            },
            modifier = Modifier.testTag("gallery_original_archive"),
        )
    }
    if (snackbar.currentSnackbarData != null) {
        RavenSnackbarHost(snackbar, applySafeDrawingInsets = false)
    }
}
