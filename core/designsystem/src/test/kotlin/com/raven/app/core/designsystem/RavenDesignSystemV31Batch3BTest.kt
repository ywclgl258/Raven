package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.NumericSegment
import com.raven.app.core.designsystem.component.RavenDownloadRowState
import com.raven.app.core.designsystem.component.RavenErrorCategory
import com.raven.app.core.designsystem.component.RavenMenuAction
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.defaultStatusPillIcon
import com.raven.app.core.designsystem.component.partitionMenuActions
import com.raven.app.core.designsystem.component.resolveAvatarInitial
import com.raven.app.core.designsystem.component.resolveDownloadRowTone
import com.raven.app.core.designsystem.component.resolveErrorCategorySpec
import com.raven.app.core.designsystem.component.resolveSnackbarDurationMs
import com.raven.app.core.designsystem.component.shouldDegradeOverlayToSheet
import com.raven.app.core.designsystem.component.shouldEmitDownloadBytesUpdate
import com.raven.app.core.designsystem.component.splitNumericSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenDesignSystemV31Batch3BTest {

    @Test
    fun `status pill default semantic prefix icons enforce colorblind dual channel`() {
        assertNull(defaultStatusPillIcon(RavenStatusTone.NEUTRAL))
        assertNotNull(defaultStatusPillIcon(RavenStatusTone.ACCENT))
        assertNotNull(defaultStatusPillIcon(RavenStatusTone.SUCCESS))
        assertNotNull(defaultStatusPillIcon(RavenStatusTone.WARNING))
        assertNotNull(defaultStatusPillIcon(RavenStatusTone.ERROR))

        val semanticIcons = listOf(
            RavenStatusTone.ACCENT,
            RavenStatusTone.SUCCESS,
            RavenStatusTone.WARNING,
            RavenStatusTone.ERROR,
        ).mapNotNull(::defaultStatusPillIcon)
        assertEquals(4, semanticIcons.toSet().size)
    }

    @Test
    fun `all 12 error categories provide non-blank copy and distinct icons`() {
        assertEquals(12, RavenErrorCategory.entries.size)
        val specs = RavenErrorCategory.entries.map(::resolveErrorCategorySpec)
        specs.forEach { spec ->
            assertTrue("Title must not be blank", spec.title.isNotBlank())
            assertTrue("Primary action label must not be blank", spec.primaryActionLabel.isNotBlank())
        }
        val uniqueIcons = specs.map { it.icon }.toSet()
        assertEquals(12, uniqueIcons.size)
    }

    @Test
    fun `snackbar duration scales by length, pins action or error to 6s, and extends 1_5x for TalkBack`() {
        // Short text (<= 4 chars): 2500ms
        assertEquals(2_500L, resolveSnackbarDurationMs("已保存", hasAction = false, isError = false))
        assertEquals(2_500L, resolveSnackbarDurationMs("收藏成功", hasAction = false, isError = false))

        // Medium text (8 chars): 2500 + 4 * 250 = 3500ms
        assertEquals(3_500L, resolveSnackbarDurationMs("已加入稍后看列表", hasAction = false, isError = false))

        // Long text capped at 5000ms
        assertEquals(
            5_000L,
            resolveSnackbarDurationMs("这是一条非常长的提示信息，用来验证最大展示时长上限", hasAction = false, isError = false),
        )

        // Action or error stays at 6000ms
        assertEquals(6_000L, resolveSnackbarDurationMs("已删除", hasAction = true, isError = false))
        assertEquals(6_000L, resolveSnackbarDurationMs("失败", hasAction = false, isError = true))

        // TalkBack x1.5 multiplier
        assertEquals(3_750L, resolveSnackbarDurationMs("已保存", hasAction = false, isError = false, touchExplorationEnabled = true))
        assertEquals(7_500L, resolveSnackbarDurationMs("这是一条非常长的提示信息用于验证放大倍率", hasAction = false, isError = false, touchExplorationEnabled = true))
        assertEquals(9_000L, resolveSnackbarDurationMs("网络错误", hasAction = false, isError = true, touchExplorationEnabled = true))
        assertEquals(9_000L, resolveSnackbarDurationMs("已删除", hasAction = true, isError = false, touchExplorationEnabled = true))
    }

    @Test
    fun `download row tone mapping covers all 13 states and enforces 2Hz bytes throttle`() {
        assertEquals(13, RavenDownloadRowState.entries.size)

        assertEquals(RavenStatusTone.NEUTRAL, resolveDownloadRowTone(RavenDownloadRowState.QUEUED))
        assertEquals(RavenStatusTone.ACCENT, resolveDownloadRowTone(RavenDownloadRowState.DOWNLOADING))
        assertEquals(RavenStatusTone.NEUTRAL, resolveDownloadRowTone(RavenDownloadRowState.PAUSED_USER))
        assertEquals(RavenStatusTone.WARNING, resolveDownloadRowTone(RavenDownloadRowState.PAUSED_METERED))
        assertEquals(RavenStatusTone.ERROR, resolveDownloadRowTone(RavenDownloadRowState.FAILED))
        assertEquals(RavenStatusTone.ACCENT, resolveDownloadRowTone(RavenDownloadRowState.VERIFYING))
        assertEquals(RavenStatusTone.ACCENT, resolveDownloadRowTone(RavenDownloadRowState.EXTRACTING))
        assertEquals(RavenStatusTone.SUCCESS, resolveDownloadRowTone(RavenDownloadRowState.COMPLETED))
        assertEquals(RavenStatusTone.NEUTRAL, resolveDownloadRowTone(RavenDownloadRowState.CANCELLED))
        assertEquals(RavenStatusTone.ERROR, resolveDownloadRowTone(RavenDownloadRowState.NO_SPACE))
        assertEquals(RavenStatusTone.ERROR, resolveDownloadRowTone(RavenDownloadRowState.PERMISSION_DENIED))
        assertEquals(RavenStatusTone.WARNING, resolveDownloadRowTone(RavenDownloadRowState.RATE_LIMITED))
        assertEquals(RavenStatusTone.NEUTRAL, resolveDownloadRowTone(RavenDownloadRowState.FILE_MISSING))

        // 2Hz throttle cap (>= 500ms)
        assertFalse(shouldEmitDownloadBytesUpdate(lastUpdateMs = 1_000L, nowMs = 1_000L))
        assertFalse(shouldEmitDownloadBytesUpdate(lastUpdateMs = 1_000L, nowMs = 1_499L))
        assertTrue(shouldEmitDownloadBytesUpdate(lastUpdateMs = 1_000L, nowMs = 1_500L))
        assertTrue(shouldEmitDownloadBytesUpdate(lastUpdateMs = 1_000L, nowMs = 2_200L))
    }

    @Test
    fun `numeric text splitter preserves decimal numbers without breaking decimal points`() {
        assertEquals(
            listOf(
                NumericSegment("1.5", isNumeric = true),
                NumericSegment(" MB / ", isNumeric = false),
                NumericSegment("2.4", isNumeric = true),
                NumericSegment(" GB", isNumeric = false),
            ),
            splitNumericSegments("1.5 MB / 2.4 GB"),
        )
        assertEquals(emptyList<NumericSegment>(), splitNumericSegments(""))
        assertEquals(listOf(NumericSegment("完成", isNumeric = false)), splitNumericSegments("完成"))
        assertEquals(
            listOf(
                NumericSegment("第 ", isNumeric = false),
                NumericSegment("12", isNumeric = true),
                NumericSegment(" / ", isNumeric = false),
                NumericSegment("48", isNumeric = true),
                NumericSegment(" 页", isNumeric = false),
            ),
            splitNumericSegments("第 12 / 48 页"),
        )
    }

    @Test
    fun `avatar initial fallback and overlay sheet degradation boundary remain exact`() {
        assertEquals("R", resolveAvatarInitial("raven"))
        assertEquals("A", resolveAvatarInitial("  alpha"))
        assertEquals("渡", resolveAvatarInitial("渡鸦"))
        assertEquals("?", resolveAvatarInitial(""))
        assertEquals("?", resolveAvatarInitial("   "))

        assertTrue(shouldDegradeOverlayToSheet(320))
        assertTrue(shouldDegradeOverlayToSheet(599))
        assertFalse(shouldDegradeOverlayToSheet(600))
        assertFalse(shouldDegradeOverlayToSheet(840))

        val (regular, destructive) = partitionMenuActions(
            listOf(
                RavenMenuAction("复制链接", destructive = false, onClick = {}),
                RavenMenuAction("删除", destructive = true, onClick = {}),
                RavenMenuAction("分享", destructive = false, onClick = {}),
            ),
        )
        assertEquals(listOf("复制链接", "分享"), regular.map { it.label })
        assertEquals(listOf("删除"), destructive.map { it.label })
    }
}
