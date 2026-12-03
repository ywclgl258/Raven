package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteSectionSpec

@Composable
internal fun SiteDownloadActions(site: SiteDescriptor, uiState: SiteFunctionsUiState, navigator: BrowseNavigator) {
    val offlineAvailable = site.supportedKinds.any { it.isVideo || it.isGallery }
    val methods = remember(site, uiState.feedSections) { site.downloadMethods(uiState.feedSections) }
    if (!offlineAvailable && methods.isEmpty()) return

    RavenGroupedSection(title = stringResource(R.string.browse_download_methods)) {
        methods.forEachIndexed { index, method ->
            if (index > 0) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = stringResource(method.title),
                subtitle = stringResource(method.subtitle),
                icon = RavenIcons.Outlined.Download,
                showChevron = true,
                onClick = { navigator.openChannel(site.id, method.section) },
                modifier = Modifier.testTag(method.tag),
            )
        }
        if (offlineAvailable) {
            if (methods.isNotEmpty()) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = stringResource(R.string.browse_site_downloads),
                value = uiState.downloadCount.takeIf { it > 0 }?.toString(),
                icon = RavenIcons.Outlined.Download,
                showChevron = true,
                onClick = { navigator.openDownloads(site.id) },
                modifier = Modifier.testTag("site_offline_downloads"),
            )
        }
    }
}

private data class DownloadMethodEntry(val title: Int, val subtitle: Int, val tag: String, val section: SiteSectionSpec)

private fun SiteDescriptor.downloadMethods(feeds: List<SiteSectionSpec>): List<DownloadMethodEntry> = buildList {
    fun channel(matches: (MediaKind) -> Boolean): SiteSectionSpec? =
        feeds.firstOrNull { !it.requiresAuth && matches(it.mediaKind ?: primaryKind) }
            ?: feeds.firstOrNull { matches(it.mediaKind ?: primaryKind) }

    if (hasCapability(SiteCapability.NATIVE_VIDEO_DOWNLOADS)) channel(MediaKind::isVideo)?.let {
        add(DownloadMethodEntry(R.string.browse_native_video_methods, R.string.browse_native_video_select, "site_native_video_downloads", it))
    }
    if (hasCapability(SiteCapability.ORIGINAL_IMAGES) || hasCapability(SiteCapability.NATIVE_GALLERY_ARCHIVES)) {
        channel(MediaKind::isGallery)?.let {
            val title = if (hasCapability(SiteCapability.NATIVE_GALLERY_ARCHIVES)) R.string.browse_native_archives else R.string.browse_native_original_images
            add(DownloadMethodEntry(title, R.string.browse_native_gallery_select, "site_native_gallery_downloads", it))
        }
    }
    if (hasCapability(SiteCapability.NATIVE_AUDIO_DOWNLOADS)) channel(MediaKind::isAudio)?.let {
        add(DownloadMethodEntry(R.string.browse_native_audio_action, R.string.browse_native_audio_browse, "site_native_audio_downloads", it))
    }
}
