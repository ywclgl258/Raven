package com.raven.app.feature.reader

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

/**
 * GalleryDetailViewModel actions as same-package extensions; call sites are unchanged.
 */

internal suspend fun GalleryDetailViewModel.handleCommand(id: Long, action: suspend (GalleryDetailEvent.RequestSaveDocument) -> Unit) =
        commands.handle(id, action)

internal fun GalleryDetailViewModel.loadDetail(forceRefresh: Boolean = false) = loader.load(forceRefresh)

internal fun GalleryDetailViewModel.refreshChapters() = loader.refreshChapters()

    /** Enqueues one chapter's full page set; the gallery engine already handles per-chapter rows. */
internal fun GalleryDetailViewModel.downloadChapter(chapter: MediaItem) = loader.downloadChapter(chapter)

    /** Enqueues the next-unread chapter plus its following four (max 5) for offline reading. */
internal fun GalleryDetailViewModel.downloadNextUnreadChapters() = loader.downloadNextUnreadChapters()

internal fun GalleryDetailViewModel.toggleSeriesFollow() = loader.toggleSeriesFollow()

internal fun GalleryDetailViewModel.toggleFavorite() = library.toggleFavorite()

internal fun GalleryDetailViewModel.toggleWatchLater() = library.toggleWatchLater()

internal fun GalleryDetailViewModel.toggleLike() = library.toggleLike()

internal fun GalleryDetailViewModel.completeDetailTutorial() = library.completeDetailTutorial()

internal fun GalleryDetailViewModel.skipAllTutorials() = library.skipAllTutorials()

internal fun GalleryDetailViewModel.openShelfPicker() = library.openShelfPicker()

internal fun GalleryDetailViewModel.dismissShelfPicker() = library.dismissShelfPicker()

internal fun GalleryDetailViewModel.setShelfMembership(shelfId: String, add: Boolean) = library.setShelfMembership(shelfId, add)

internal fun GalleryDetailViewModel.createShelfAndAdd(name: String) = library.createShelfAndAdd(name)

internal fun GalleryDetailViewModel.deleteBookmark(bookmarkId: String) = library.deleteBookmark(bookmarkId)

internal fun GalleryDetailViewModel.openDownloadSheet() = downloadPlanner.openDownloadSheet()

internal fun GalleryDetailViewModel.dismissDownloadSheet() = downloadPlanner.dismissDownloadSheet()

internal fun GalleryDetailViewModel.setDownloadAll(downloadAll: Boolean) = downloadPlanner.setDownloadAll(downloadAll)

internal fun GalleryDetailViewModel.setDownloadPreferOriginal(preferOriginal: Boolean?) = downloadPlanner.setPreferOriginal(preferOriginal)

internal fun GalleryDetailViewModel.updateDownloadRangeInput(raw: String) = downloadPlanner.updateDownloadRangeInput(raw)

internal fun GalleryDetailViewModel.confirmDownload() = downloadPlanner.confirmDownload()

internal fun GalleryDetailViewModel.formatTagLabel(tag: TagRef): String = formatTagLabelInternal(tag, state().translateTags)

internal fun GalleryDetailViewModel.openTagActions(tag: TagRef) = tagActions.open(tag)

internal fun GalleryDetailViewModel.dismissTagActions() = tagActions.dismissTag()

internal fun GalleryDetailViewModel.openAuthorActions(author: AuthorRef) = tagActions.openAuthor(author)

internal fun GalleryDetailViewModel.dismissAuthorActions() = tagActions.dismissAuthor()

internal fun GalleryDetailViewModel.toggleTagFavorite(tag: TagRef) = tagActions.toggleFavorite(tag)

internal fun GalleryDetailViewModel.toggleTagSubscription(tag: TagRef) = tagActions.toggleSubscription(tag)

internal fun GalleryDetailViewModel.saveCustomTagTranslation(tag: TagRef, chineseName: String) = tagActions.saveCustomTranslation(tag, chineseName)
