package com.raven.app.shared.reader.model

import androidx.compose.runtime.Immutable
import com.raven.app.shared.browse.image.RavenSiteImageRequest

/** Four canonical reading modes supported by `:shared:feature-reader`. */
enum class ReaderMode(val label: String) {
    STRIP("条漫"),
    LTR("左→右"),
    RTL("右→左"),
    SPREAD("双页"),
}

/** Page scaling policy inside the reader viewport. */
enum class ReaderFit(val label: String) {
    WIDTH("适应宽度"),
    HEIGHT("适应高度"),
    ORIGINAL("原始尺寸"),
}

/** Optional reader color filter interpolated by `colorFilterIntensity` (`0..100`). */
enum class ReaderColorFilter(val label: String) {
    NONE("原色"),
    WARM_EYE_CARE("护眼暖色"),
    GRAYSCALE("灰度"),
    INVERT("反色"),
}

/** Platform-agnostic keyboard/shortcut actions handled by [com.raven.app.shared.reader.state.ReaderStateHolder]. */
enum class ReaderKeyAction {
    PREV_OR_LEFT,
    NEXT_OR_RIGHT,
    PAGE_UP,
    PAGE_DOWN,
    SPACE,
    ZOOM_IN,
    ZOOM_OUT,
    RESET_ZOOM,
    TOGGLE_HUD,
    ESCAPE,
}

/** Single comic/gallery page item loaded from a site plugin or local CBZ archive. */
@Immutable
data class ReaderPageItem(
    val index: Int,
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
    val headers: Map<String, String> = emptyMap(),
    val jmChapterId: Long? = null,
    val jmFilenameStem: String? = null,
) {
    val isWide: Boolean
        get() = width > 0 && height > 0 && width > height

    fun toImageRequest(siteId: String): RavenSiteImageRequest = RavenSiteImageRequest(
        siteId = siteId,
        url = url,
        headers = headers,
        jmChapterId = jmChapterId,
        jmFilenameStem = jmFilenameStem,
    )
}

/** Chapter entry displayed in the chapter picker sheet. */
@Immutable
data class ReaderChapterItem(
    val id: String,
    val title: String,
    val order: Int,
    val pageCount: Int = 0,
)

/** Loaded work metadata and active chapter pages. */
@Immutable
data class ReaderWorkDetail(
    val siteId: String,
    val workId: String,
    val title: String,
    val chapters: List<ReaderChapterItem> = emptyList(),
    val activeChapterId: String = "",
    val pages: List<ReaderPageItem> = emptyList(),
    val author: String = "",
    val coverUrl: String = "",
)

/** Persisted reader layout and visual preferences. */
@Immutable
data class ReaderPreferencesState(
    val mode: ReaderMode = ReaderMode.STRIP,
    val fit: ReaderFit = ReaderFit.WIDTH,
    val colorFilter: ReaderColorFilter = ReaderColorFilter.NONE,
    val colorFilterIntensity: Int = 0,
    val combineCover: Boolean = true,
    val spreadSoloWidePages: Boolean = true,
    val spreadPageOffset: Int = 0,
    val stripPageGapDp: Int = 8,
)

/** Logical viewport slot representing either one page or a paired two-page spread. */
@Immutable
sealed interface ReaderSpreadSlot {
    val pages: List<ReaderPageItem>

    data class Single(val page: ReaderPageItem) : ReaderSpreadSlot {
        override val pages: List<ReaderPageItem> get() = listOf(page)
    }

    data class Double(
        val leading: ReaderPageItem,
        val trailing: ReaderPageItem,
    ) : ReaderSpreadSlot {
        override val pages: List<ReaderPageItem> get() = listOf(leading, trailing)
    }
}
