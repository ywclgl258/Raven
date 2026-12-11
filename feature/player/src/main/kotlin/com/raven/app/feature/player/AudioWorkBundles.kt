package com.raven.app.feature.player

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.MutableState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.model.MediaItem

/** 音声作品页依赖的本地存储后端集合。 */
internal data class AudioWorkRepositories(
    val favoriteRepository: FavoriteRepository? = null,
    val shelfRepository: ShelfRepository? = null,
    val historyRepository: HistoryRepository? = null,
    val privateLibrary: PrivateLibraryAccess? = null,
    val mediaTagCacheRepository: MediaTagCacheRepository? = null,
    val preferencesRepository: PreferencesRepository? = null,
)

/** 音声作品页顶部的导航入口。 */
internal data class AudioWorkViewportActions(
    val onBack: () -> Unit,
    val onOpenSearch: (String) -> Unit,
    val onOpenMedia: (MediaItem) -> Unit,
    val onOpenQueueItem: (MediaItem, String) -> Unit,
)

/** 音声作品页的内容与滚动状态。 */
internal data class AudioWorkViewportState(
    val ui: AudioWorkUiState,
    val queue: PlaybackQueueSession?,
    val snackbarHostState: SnackbarHostState,
    val compactListState: LazyListState,
    val wideLeftScrollState: ScrollState,
    val scrollThresholdPx: Float,
    val topBarClearance: Dp,
    val compactScrollFraction: Float,
    val effectiveAmbientTint: Color?,
    val density: Density,
)

/** 音声作品页的弹层、顶栏测量与下载能力。 */
internal data class AudioWorkViewportChrome(
    val activeSheetState: MutableState<AudioWorkSheet?>,
    val measuredTopBarHeightDpState: MutableState<Dp>,
    val canDownloadAudio: Boolean,
)
