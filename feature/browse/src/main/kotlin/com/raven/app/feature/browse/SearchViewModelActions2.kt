package com.raven.app.feature.browse

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId

/**
 * SearchViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun SearchViewModel.inspectShelfTarget(item: MediaItem?) = cards.shelves.inspectItem(item)

internal fun SearchViewModel.toggleWatchLater(item: MediaItem) = cards.shelves.toggleWatchLater(item)

internal fun SearchViewModel.setShelfMembership(shelfId: String, item: MediaItem, add: Boolean) = cards.shelves.setMembership(shelfId, item, add)

internal fun SearchViewModel.createShelfAndAdd(name: String, item: MediaItem) = cards.shelves.createShelfAndAdd(name, item)

internal fun SearchViewModel.toggleFavorite(item: MediaItem) { cards.media?.toggleFavorite(item) }

internal fun SearchViewModel.downloadMedia(item: MediaItem) { cards.media?.download(item) }

internal fun SearchViewModel.clearActionMessage(id: Long) { cards.media?.clearMessage(id) }

internal fun SearchViewModel.submitSearch(
        overrideMode: SearchMode? = null,
        overrideSingleSiteId: SiteId? = null,
        overrideCrossSiteIds: List<SiteId>? = null,
    ) = session.submit(overrideMode, overrideSingleSiteId, overrideCrossSiteIds)

internal fun SearchViewModel.loadNextSingleSitePage() = session.loadNextSingleSitePage()

internal fun SearchViewModel.retryCrossSite(siteId: SiteId) = session.retryCrossSite(siteId)

internal fun SearchViewModel.loadMoreCrossSite(siteId: SiteId) = session.loadMoreCrossSite(siteId)

    /** Resolve public links and hide private-site previews while the private library is locked. */
internal fun SearchViewModel.resolveOpenLinkPreview(rawText: String): OpenLinkPreview? {
        val preview = siteRegistry.resolveOpenLinkPreview(rawText) ?: return null
        val policy = browseSites.policy()
        if (privateLibrary != null && policy?.allowsSite(preview.siteId) != true) return null
        return preview
    }
