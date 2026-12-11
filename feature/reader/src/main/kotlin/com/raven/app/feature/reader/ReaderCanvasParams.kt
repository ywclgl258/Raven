package com.raven.app.feature.reader

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ColorFilter
import com.raven.app.core.designsystem.theme.ReaderSurfacePalette
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.model.ReaderFit
import kotlinx.coroutines.flow.SharedFlow

/** 单页画布的页面内容快照。 */
internal data class ReaderPageContent(
    val pageKey: Any,
    val pageNumber: Int,
    val loadedPage: LoadedReaderPage?,
    val errorMessage: String?,
    val fit: ReaderFit,
    val cropPercent: Int,
    val colorFilter: ColorFilter?,
    val autoTrim: NormalizedCropRect,
)

/** 画布的轻点、重试、缩放与翻页回调集合。 */
@Immutable
internal data class ReaderCanvasActions(
    val onSingleTap: () -> Unit,
    val onRetry: () -> Unit,
    val onZoomedChanged: (Boolean) -> Unit,
    val onPreviousPage: () -> Unit,
    val onNextPage: () -> Unit,
)

/** 画布视口配置：点击区、阅读方向、宽页半页、背景与键盘缩放。 */
@Immutable
internal data class ReaderCanvasViewport(
    val tapZoneConfig: TapZoneConfig = TapZoneConfig(),
    val tapZoneActions: TapZoneActionsMap? = null,
    val isRtl: Boolean = false,
    val widePageHalf: WidePageHalf = WidePageHalf.FULL,
    val smartEdgeBackground: Boolean = false,
    val supportsSmartEdge: Boolean = true,
    val keyboardZoomSteps: SharedFlow<Float>? = null,
)

/** 跨页画布的跨页内容快照。 */
internal data class ReaderSpreadSheet(
    val sheetKey: Any,
    val sheetPages: List<Int>,
    val pagesMap: Map<Int, LoadedReaderPage>,
    val errorsMap: Map<Int, String>,
    val cropPercent: Int,
    val colorFilter: ColorFilter?,
    val autoTrimForPage: (Int) -> NormalizedCropRect,
)

/** 跨页画布的轻点、重试、缩放与翻页回调集合。 */
@Immutable
internal data class ReaderSpreadActions(
    val onSingleTap: () -> Unit,
    val onRetryPage: (Int) -> Unit,
    val onZoomedChanged: (Boolean) -> Unit,
    val onPreviousPage: () -> Unit,
    val onNextPage: () -> Unit,
)

/** 跨页画布的视口配置。 */
@Immutable
internal data class ReaderSpreadViewport(
    val surface: ReaderSurfacePalette,
    val tapZoneConfig: TapZoneConfig = TapZoneConfig(),
    val tapZoneActions: TapZoneActionsMap? = null,
    val smartEdgeBackground: Boolean = false,
    val bookPostureSplit: BookPostureSplit? = null,
    val rtl: Boolean = false,
    val keyboardZoomSteps: SharedFlow<Float>? = null,
)
