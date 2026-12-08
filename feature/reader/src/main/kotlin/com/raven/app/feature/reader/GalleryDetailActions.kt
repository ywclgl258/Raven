package com.raven.app.feature.reader

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.flow.StateFlow

/**
 * Immutable event sink for the gallery detail screen. Built once in [GalleryDetailScreen] from the
 * ViewModel and threaded through child composables so they never see the ViewModel itself.
 */
@Stable
internal class GalleryDetailActions(
    val pendingCommands: StateFlow<List<ReaderPendingCommand<GalleryDetailEvent.RequestSaveDocument>>>,
    val loadDetail: () -> Unit,
    val clearSnackbar: () -> Unit,
    val completeSafExport: (PreparedExport, Uri?, Context) -> Unit,
    val handleCommand: suspend (Long, suspend (GalleryDetailEvent.RequestSaveDocument) -> Unit) -> Unit,
    val refreshChapters: () -> Unit,
    val deleteBookmark: (String) -> Unit,
    val downloadChapter: (MediaItem) -> Unit,
    val downloadNextUnreadChapters: () -> Unit,
    val formatTagLabel: (TagRef) -> String,
    val openTagActions: (TagRef) -> Unit,
    val dismissTagActions: () -> Unit,
    val toggleTagSubscription: (TagRef) -> Unit,
    val saveCustomTagTranslation: (TagRef, String) -> Unit,
    val openAuthorActions: (AuthorRef) -> Unit,
    val dismissAuthorActions: () -> Unit,
    val toggleWatchLater: () -> Unit,
    val toggleFavorite: () -> Unit,
    val toggleLike: () -> Unit,
    val toggleSeriesFollow: () -> Unit,
    val openShelfPicker: () -> Unit,
    val dismissShelfPicker: () -> Unit,
    val setShelfMembership: (String, Boolean) -> Unit,
    val createShelfAndAdd: (String) -> Unit,
    val completeDetailTutorial: () -> Unit,
    val skipAllTutorials: () -> Unit,
    val openDownloadSheet: () -> Unit,
    val dismissDownloadSheet: () -> Unit,
    val setDownloadAll: (Boolean) -> Unit,
    val setDownloadPreferOriginal: (Boolean?) -> Unit,
    val updateDownloadRangeInput: (String) -> Unit,
    val confirmDownload: () -> Unit,
    val exportCbz: () -> Unit,
)

/** Builds the immutable gallery detail event sink from the screen's ViewModel. */
internal fun galleryDetailActions(viewModel: GalleryDetailViewModel): GalleryDetailActions = GalleryDetailActions(
    pendingCommands = viewModel.pendingCommands,
    loadDetail = { viewModel.loadDetail(forceRefresh = true) },
    clearSnackbar = viewModel::clearSnackbar,
    completeSafExport = { prepared, uri, context ->
        viewModel.completeSafExport(prepared, uri, context.contentResolver)
    },
    handleCommand = viewModel::handleCommand,
    refreshChapters = viewModel::refreshChapters,
    deleteBookmark = viewModel::deleteBookmark,
    downloadChapter = viewModel::downloadChapter,
    downloadNextUnreadChapters = viewModel::downloadNextUnreadChapters,
    formatTagLabel = viewModel::formatTagLabel,
    openTagActions = viewModel::openTagActions,
    dismissTagActions = viewModel::dismissTagActions,
    toggleTagSubscription = viewModel::toggleTagSubscription,
    saveCustomTagTranslation = viewModel::saveCustomTagTranslation,
    openAuthorActions = viewModel::openAuthorActions,
    dismissAuthorActions = viewModel::dismissAuthorActions,
    toggleWatchLater = viewModel::toggleWatchLater,
    toggleFavorite = viewModel::toggleFavorite,
    toggleLike = viewModel::toggleLike,
    toggleSeriesFollow = viewModel::toggleSeriesFollow,
    openShelfPicker = viewModel::openShelfPicker,
    dismissShelfPicker = viewModel::dismissShelfPicker,
    setShelfMembership = viewModel::setShelfMembership,
    createShelfAndAdd = viewModel::createShelfAndAdd,
    completeDetailTutorial = viewModel::completeDetailTutorial,
    skipAllTutorials = viewModel::skipAllTutorials,
    openDownloadSheet = viewModel::openDownloadSheet,
    dismissDownloadSheet = viewModel::dismissDownloadSheet,
    setDownloadAll = viewModel::setDownloadAll,
    setDownloadPreferOriginal = viewModel::setDownloadPreferOriginal,
    updateDownloadRangeInput = viewModel::updateDownloadRangeInput,
    confirmDownload = viewModel::confirmDownload,
    exportCbz = { viewModel.exportCbz() },
)
