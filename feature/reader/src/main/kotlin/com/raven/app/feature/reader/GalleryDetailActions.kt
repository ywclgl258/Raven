package com.raven.app.feature.reader

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Stable
import com.raven.app.core.media.reader.PreparedExport
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.flow.StateFlow

/** 详情加载、导出通道与章节刷新。 */
@Stable
internal class GalleryLoadActions(
    val pendingCommands: StateFlow<List<ReaderPendingCommand<GalleryDetailEvent.RequestSaveDocument>>>,
    val loadDetail: () -> Unit,
    val loadPreview: suspend (Int) -> Bitmap?,
    val clearSnackbar: (Long?) -> Unit,
    val completeSafExport: (PreparedExport, Uri?, Context) -> Unit,
    val handleCommand: suspend (Long, suspend (GalleryDetailEvent.RequestSaveDocument) -> Unit) -> Unit,
    val refreshChapters: () -> Unit,
    val loadSimilarWorks: suspend () -> Unit,
)

/** 书签与章节下载。 */
@Stable
internal class GalleryChapterActions(
    val deleteBookmark: (String) -> Unit,
    val downloadChapter: (MediaItem) -> Unit,
    val downloadNextUnreadChapters: () -> Unit,
)

/** 标签与作者元数据。 */
@Stable
internal class GalleryMetadataActions(
    val formatTagLabel: (TagRef) -> String,
    val openTagActions: (TagRef) -> Unit,
    val dismissTagActions: () -> Unit,
    val toggleTagSubscription: (TagRef) -> Unit,
    val saveCustomTagTranslation: (TagRef, String) -> Unit,
    val openAuthorActions: (AuthorRef) -> Unit,
    val dismissAuthorActions: () -> Unit,
)

/** 收藏、稍后看与片单。 */
@Stable
internal class GalleryCollectionActions(
    val toggleWatchLater: () -> Unit,
    val toggleFavorite: () -> Unit,
    val toggleLike: () -> Unit,
    val toggleSeriesFollow: () -> Unit,
    val openShelfPicker: () -> Unit,
    val dismissShelfPicker: () -> Unit,
    val setShelfMembership: (String, Boolean) -> Unit,
    val createShelfAndAdd: (String) -> Unit,
)

/** 下载面板与导出。 */
@Stable
internal class GalleryDownloadActions(
    val openDownloadSheet: () -> Unit,
    val dismissDownloadSheet: () -> Unit,
    val setDownloadAll: (Boolean) -> Unit,
    val setDownloadPreferOriginal: (Boolean?) -> Unit,
    val updateDownloadRangeInput: (String) -> Unit,
    val deleteDownload: (DownloadItem) -> Unit,
    val confirmDownload: () -> Unit,
    val exportCbz: () -> Unit,
)

/** 新手引导。 */
@Stable
internal class GalleryTutorialActions(
    val completeDetailTutorial: () -> Unit,
    val skipAllTutorials: () -> Unit,
)

/**
 * Immutable event sink for the gallery detail screen. Built once in [GalleryDetailScreen] from the
 * ViewModel and threaded through child composables so they never see the ViewModel itself.
 */
@Stable
internal class GalleryDetailActions(
    val work: ReaderWork,
    val loadActions: GalleryLoadActions,
    val chapterActions: GalleryChapterActions,
    val metadataActions: GalleryMetadataActions,
    val collectionActions: GalleryCollectionActions,
    val downloadActions: GalleryDownloadActions,
    val tutorialActions: GalleryTutorialActions,
)

/** Builds the immutable gallery detail event sink from the screen's ViewModel. */
internal fun galleryDetailActions(viewModel: GalleryDetailViewModel, work: ReaderWork): GalleryDetailActions = GalleryDetailActions(
    work = work,
    loadActions = GalleryLoadActions(
        pendingCommands = viewModel.pendingCommands,
        loadPreview = viewModel::loadPreview,
        loadDetail = { viewModel.loadDetail(forceRefresh = true) },
        clearSnackbar = viewModel::clearSnackbar,
        completeSafExport = { prepared, uri, context ->
            viewModel.completeSafExport(prepared, uri, context.contentResolver)
        },
        handleCommand = viewModel::handleCommand,
        refreshChapters = viewModel::refreshChapters,
        loadSimilarWorks = viewModel::loadSimilarWorks,
    ),
    chapterActions = GalleryChapterActions(
        deleteBookmark = viewModel::deleteBookmark,
        downloadChapter = viewModel::downloadChapter,
        downloadNextUnreadChapters = viewModel::downloadNextUnreadChapters,
    ),
    metadataActions = GalleryMetadataActions(
        formatTagLabel = viewModel::formatTagLabel,
        openTagActions = viewModel::openTagActions,
        dismissTagActions = viewModel::dismissTagActions,
        toggleTagSubscription = viewModel::toggleTagSubscription,
        saveCustomTagTranslation = viewModel::saveCustomTagTranslation,
        openAuthorActions = viewModel::openAuthorActions,
        dismissAuthorActions = viewModel::dismissAuthorActions,
    ),
    collectionActions = GalleryCollectionActions(
        toggleWatchLater = viewModel::toggleWatchLater,
        toggleFavorite = viewModel::toggleFavorite,
        toggleLike = viewModel::toggleLike,
        toggleSeriesFollow = viewModel::toggleSeriesFollow,
        openShelfPicker = viewModel::openShelfPicker,
        dismissShelfPicker = viewModel::dismissShelfPicker,
        setShelfMembership = viewModel::setShelfMembership,
        createShelfAndAdd = viewModel::createShelfAndAdd,
    ),
    downloadActions = GalleryDownloadActions(
        openDownloadSheet = viewModel::openDownloadSheet,
        dismissDownloadSheet = viewModel::dismissDownloadSheet,
        setDownloadAll = viewModel::setDownloadAll,
        setDownloadPreferOriginal = viewModel::setDownloadPreferOriginal,
        updateDownloadRangeInput = viewModel::updateDownloadRangeInput,
        deleteDownload = viewModel.downloadPlanner::deleteDownload,
        confirmDownload = viewModel::confirmDownload,
        exportCbz = { viewModel.exportCbz() },
    ),
    tutorialActions = GalleryTutorialActions(
        completeDetailTutorial = viewModel::completeDetailTutorial,
        skipAllTutorials = viewModel::skipAllTutorials,
    ),
)
