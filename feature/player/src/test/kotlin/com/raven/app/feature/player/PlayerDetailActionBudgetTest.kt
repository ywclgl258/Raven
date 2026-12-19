package com.raven.app.feature.player

import com.raven.app.core.designsystem.component.RAVEN_HIGH_EMPHASIS_ACTION_BUDGET
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.0 detail-page gates: high-emphasis actions (RavenPrimaryButton / RavenWorkPrimaryAction /
 * RavenGlassButton) stay within the per-surface budget, same-group buttons never differ by size,
 * the detail action bar keeps its five-slot cap, and queue sheets request the Medium detent so
 * the half-screen inset glass can switch to the edge-to-edge ULTRA_THICK surface on expand.
 */
class PlayerDetailActionBudgetTest {

    private val highEmphasisCalls = Regex("""\b(RavenPrimaryButton|RavenWorkPrimaryAction|RavenGlassButton)\s*\(""")

    private fun moduleRoot(): File {
        val candidates = listOf(File("."), File("feature/player"), File("../feature/player"))
        return candidates.firstOrNull { File(it, "src/main/kotlin").isDirectory }
            ?: error("Cannot locate feature/player sources from cwd=${System.getProperty("user.dir")}")
    }

    private fun playerSource(fileName: String): String {
        val file = File(moduleRoot(), "src/main/kotlin/com/raven/app/feature/player/$fileName")
        check(file.isFile) { "Missing source $fileName" }
        return stripComments(file.readText())
    }

    private fun countHighEmphasis(files: List<String>): Int =
        files.sumOf { file -> highEmphasisCalls.findAll(playerSource(file)).count() }

    @Test
    fun highEmphasisBudgetIsTwoPerSurface() {
        assertEquals(2, RAVEN_HIGH_EMPHASIS_ACTION_BUDGET)
    }

    @Test
    fun videoDetailSurfaceKeepsHighEmphasisActionsWithinBudget() {
        val files = listOf(
            "PlayerDetailPane.kt", "PlayerDetailActionsSection.kt", "PlayerDetailActions.kt",
            "PlayerDetailSections.kt", "PlayerDetailQueueSection.kt", "PlayerDetailBookmarksSection.kt",
            "PlayerDetailCommentsSection.kt", "PlayerDetailDescriptionSection.kt", "PlayerDetailMetadataSection.kt",
            "PlayerDetailRelatedSection.kt", "PlayerDetailTagsSection.kt", "PlayerDetailRows.kt", "PlayerEpisodes.kt",
        )
        val total = countHighEmphasis(files)
        assertTrue(
            "video detail surface high-emphasis actions must stay within $RAVEN_HIGH_EMPHASIS_ACTION_BUDGET, got $total",
            total in 1..RAVEN_HIGH_EMPHASIS_ACTION_BUDGET,
        )
        assertEquals(
            "only the queue next card carries the video detail primary action",
            1,
            highEmphasisCalls.findAll(playerSource("PlayerDetailSections.kt")).count(),
        )
    }

    @Test
    fun audioDetailSurfaceKeepsHighEmphasisActionsWithinBudget() {
        val files = listOf(
            "AudioWorkScreen.kt", "AudioWorkBody.kt", "AudioWorkHero.kt", "AudioWorkActions.kt",
            "AudioWorkDetailSections.kt", "AudioWorkBundles.kt", "AudioPlaybackPanel.kt",
            "AudioProgressControls.kt", "AudioTransportControls.kt", "AudioTrackList.kt", "AudioWorkOfflineDetail.kt",
        )
        val total = countHighEmphasis(files)
        assertTrue(
            "audio detail surface high-emphasis actions must stay within $RAVEN_HIGH_EMPHASIS_ACTION_BUDGET, got $total",
            total in 1..RAVEN_HIGH_EMPHASIS_ACTION_BUDGET,
        )
        assertEquals(
            "only the primary action bar carries the audio detail primary action",
            1,
            highEmphasisCalls.findAll(playerSource("AudioWorkActions.kt")).count(),
        )
    }

    @Test
    fun detailPrimaryAndSecondaryButtonsShareTheSameSize() {
        val source = playerSource("AudioWorkActions.kt")
        val primaryBar = source.substringAfter("internal fun AudioPrimaryActionBar(")
            .substringBefore("internal fun AudioUtilityPill")
        assertTrue("restart secondary must exist", primaryBar.contains("RavenSecondaryButton("))
        assertTrue("restart secondary keeps the Large size tier", primaryBar.contains("size = RavenButtonSize.Large"))
        assertTrue(
            "same-group primary/secondary must not differ by button size",
            !primaryBar.contains("RavenButtonSize.Small") && !primaryBar.contains("RavenButtonSize.Medium"),
        )
    }

    @Test
    fun detailActionBarSlotBudgetStaysAtFive() {
        val personalCount = Regex("RavenDetailActionItem\\(").findAll(playerSource("PlayerPersonalActions.kt")).count()
        val mediaCount = Regex("RavenDetailActionItem\\(").findAll(playerSource("PlayerMediaActions.kt")).count()
        val slots = personalCount + mediaCount + 1
        assertTrue("detail action slots must stay within 5, got $slots", slots <= 5)
        assertTrue(playerSource("PlayerDetailActions.kt").contains("buildPlayerPersonalActionItems"))
        assertTrue(playerSource("PlayerDetailActions.kt").contains("buildPlayerMediaActionItems"))
    }

    @Test
    fun queueSheetsRequestMediumDetentForMaterialSwitch() {
        val queue = playerSource("PlayerQueueSheet.kt")
        assertTrue("video queue sheet must request the Medium detent", queue.contains("detent = RavenSheetDetent.Medium"))
        val audioSheets = playerSource("AudioPlaylistSheets.kt")
        assertEquals(
            "playlist and shelf-queue sheets must both request the Medium detent",
            2,
            Regex("detent = RavenSheetDetent\\.Medium").findAll(audioSheets).count(),
        )
    }

    private fun stripComments(source: String): String {
        val out = StringBuilder(source.length)
        var index = 0
        var inString = false
        var inLineComment = false
        var inBlockComment = false
        while (index < source.length) {
            val c = source[index]
            if (inLineComment) {
                if (c == '\n') { inLineComment = false; out.append(c) }
                index++
            } else if (inBlockComment) {
                if (c == '*' && index + 1 < source.length && source[index + 1] == '/') {
                    inBlockComment = false; index += 2
                } else index++
            } else if (inString) {
                out.append(c)
                if (c == '\\' && index + 1 < source.length) {
                    out.append(source[index + 1]); index += 2
                } else { if (c == '"') inString = false; index++ }
            } else if (c == '/' && index + 1 < source.length && source[index + 1] == '/') {
                inLineComment = true; index += 2
            } else if (c == '/' && index + 1 < source.length && source[index + 1] == '*') {
                inBlockComment = true; index += 2
            } else {
                out.append(c); if (c == '"') inString = true; index++
            }
        }
        return out.toString()
    }
}