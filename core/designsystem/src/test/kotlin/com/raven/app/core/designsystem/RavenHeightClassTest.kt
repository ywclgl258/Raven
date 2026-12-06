package com.raven.app.core.designsystem

import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.HERO_TALKBACK_MIN_AUTO_ADVANCE_MS
import com.raven.app.core.designsystem.component.MANGA_MIN_CARD_WIDTH_DP
import com.raven.app.core.designsystem.component.RAVEN_LIST_PANE_COMPACT_DP
import com.raven.app.core.designsystem.component.RAVEN_LIST_PANE_EXTRA_LARGE_DP
import com.raven.app.core.designsystem.component.RAVEN_LIST_PANE_WIDE_DP
import com.raven.app.core.designsystem.component.RAVEN_TOP_BAR_MIN_HEIGHT_EXPANDED
import com.raven.app.core.designsystem.component.RAVEN_TOP_BAR_MIN_HEIGHT_SHORT
import com.raven.app.core.designsystem.component.VIDEO_MIN_CARD_WIDTH_DP
import com.raven.app.core.designsystem.component.formatHeroPageCounter
import com.raven.app.core.designsystem.component.heroBannerHeight
import com.raven.app.core.designsystem.component.isCompactShortNavigationRail
import com.raven.app.core.designsystem.component.resolveAnchoredSheetMaxHeight
import com.raven.app.core.designsystem.component.resolveGridColumns
import com.raven.app.core.designsystem.component.resolveHeroAutoAdvanceMillis
import com.raven.app.core.designsystem.component.resolveListDetailExpanded
import com.raven.app.core.designsystem.component.resolveListDetailPaneWidthDp
import com.raven.app.core.designsystem.component.resolveTopBarMinHeight
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenWindowClass
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenHeightClassTest {

    @Test
    fun `height class and extra large window class resolve exact boundaries`() {
        assertEquals(RavenHeightClass.SHORT, resolveRavenHeightClass(360))
        assertEquals(RavenHeightClass.SHORT, resolveRavenHeightClass(479))
        assertEquals(RavenHeightClass.NORMAL, resolveRavenHeightClass(480))
        assertEquals(RavenHeightClass.NORMAL, resolveRavenHeightClass(719))
        assertEquals(RavenHeightClass.TALL, resolveRavenHeightClass(720))
        assertEquals(RavenHeightClass.TALL, resolveRavenHeightClass(900))

        assertEquals(RavenWindowClass.LARGE, RavenLayout.windowClassForWidth(1599))
        assertEquals(RavenWindowClass.EXTRA_LARGE, RavenLayout.windowClassForWidth(1600))
        assertEquals(400.dp, RavenLayout.computeDialogWidth(1599))
        assertEquals(480.dp, RavenLayout.computeDialogWidth(1600))
    }

    @Test
    fun `list detail disables dual pane on SHORT and uses 360 400 440 pane widths on NORMAL and TALL`() {
        // Landscape phones (851x393, 915x412) are wide enough for 840dp but SHORT height -> single pane
        assertFalse(resolveListDetailExpanded(widthDp = 851, heightDp = 393))
        assertFalse(resolveListDetailExpanded(widthDp = 915, heightDp = 412))
        assertEquals(0, resolveListDetailPaneWidthDp(widthDp = 851, heightDp = 393))
        assertEquals(0, resolveListDetailPaneWidthDp(widthDp = 1600, heightDp = 479))

        assertTrue(resolveListDetailExpanded(widthDp = 840, heightDp = 480))
        assertEquals(360, RAVEN_LIST_PANE_COMPACT_DP)
        assertEquals(400, RAVEN_LIST_PANE_WIDE_DP)
        assertEquals(440, RAVEN_LIST_PANE_EXTRA_LARGE_DP)
        assertEquals(360, resolveListDetailPaneWidthDp(widthDp = 840, heightDp = 600))
        assertEquals(360, resolveListDetailPaneWidthDp(widthDp = 1199, heightDp = 720))
        assertEquals(400, resolveListDetailPaneWidthDp(widthDp = 1200, heightDp = 720))
        assertEquals(400, resolveListDetailPaneWidthDp(widthDp = 1599, heightDp = 800))
        assertEquals(440, resolveListDetailPaneWidthDp(widthDp = 1600, heightDp = 800))
    }

    @Test
    fun `hero banner clamps on SHORT height, keeps portrait 430dp unchanged, and enforces TalkBack pacing`() {
        // Portrait NORMAL and TALL keep 430dp unchanged
        assertEquals(430.dp, heroBannerHeight(430.dp, screenHeightDp = 480))
        assertEquals(430.dp, heroBannerHeight(430.dp, screenHeightDp = 720))
        assertEquals(430.dp, heroBannerHeight(430.dp, screenHeightDp = 844))

        // SHORT heights clamp to [240dp, 0.6 * h]
        val landscape412 = heroBannerHeight(430.dp, screenHeightDp = 412)
        assertTrue("Expected >= 240dp at h=412, got $landscape412", landscape412 >= 240.dp)
        assertTrue("Expected <= 0.6 * 412dp, got $landscape412", landscape412 <= (412 * 0.60f).dp)

        val landscape450 = heroBannerHeight(430.dp, screenHeightDp = 450)
        assertEquals(270.dp, landscape450)
        assertEquals(240.dp, heroBannerHeight(430.dp, screenHeightDp = 360))

        // TalkBack auto-advance interval >= 12_000ms and page counter semantics
        assertEquals(6_000L, resolveHeroAutoAdvanceMillis(6_000L, touchExplorationEnabled = false))
        assertEquals(HERO_TALKBACK_MIN_AUTO_ADVANCE_MS, resolveHeroAutoAdvanceMillis(6_000L, touchExplorationEnabled = true))
        assertEquals(15_000L, resolveHeroAutoAdvanceMillis(15_000L, touchExplorationEnabled = true))
        assertEquals("第 1 页，共 5 页", formatHeroPageCounter(currentPage = 0, itemCount = 5))
        assertEquals("第 3 页，共 5 页", formatHeroPageCounter(currentPage = 2, itemCount = 5))
    }

    @Test
    fun `short height degradations cover rail, top bar, sheet, and 320x360 minimum supported window`() {
        assertTrue(isCompactShortNavigationRail(NavigationSuiteType.NavigationRail, heightDp = 360))
        assertFalse(isCompactShortNavigationRail(NavigationSuiteType.NavigationRail, heightDp = 480))
        assertFalse(isCompactShortNavigationRail(NavigationSuiteType.NavigationBar, heightDp = 360))

        assertEquals(RAVEN_TOP_BAR_MIN_HEIGHT_SHORT, resolveTopBarMinHeight(RavenHeightClass.SHORT, expanded = true))
        assertEquals(RAVEN_TOP_BAR_MIN_HEIGHT_EXPANDED, resolveTopBarMinHeight(RavenHeightClass.NORMAL, expanded = true))
        assertEquals(RAVEN_TOP_BAR_MIN_HEIGHT_EXPANDED, resolveTopBarMinHeight(RavenHeightClass.TALL, expanded = true))

        assertFalse(RavenLayout.supportsCenteredSheet(widthDp = 840, heightDp = 479))
        val shortSheetCap = resolveAnchoredSheetMaxHeight(viewportHeightDp = 400)
        assertNotNull(shortSheetCap)
        assertEquals(360.dp, shortSheetCap)
        assertNull(resolveAnchoredSheetMaxHeight(viewportHeightDp = 480))

        // Minimum supported window 320dp x 360dp produces strictly positive, valid metrics
        assertEquals(RavenWindowClass.COMPACT, RavenLayout.windowClassForWidth(320))
        assertEquals(RavenHeightClass.SHORT, resolveRavenHeightClass(360))
        assertTrue(RavenLayout.computeDialogWidth(320) >= 240.dp)
        assertTrue(heroBannerHeight(430.dp, 360) >= 240.dp)
        assertEquals(2, resolveGridColumns(320, MANGA_MIN_CARD_WIDTH_DP))
        assertEquals(2, resolveGridColumns(320, VIDEO_MIN_CARD_WIDTH_DP))
        assertEquals(0, resolveListDetailPaneWidthDp(320, 360))
        assertTrue((resolveAnchoredSheetMaxHeight(360) ?: 0.dp) > 0.dp)
    }
}
