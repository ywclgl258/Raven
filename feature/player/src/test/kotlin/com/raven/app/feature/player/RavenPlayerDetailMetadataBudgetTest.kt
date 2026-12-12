package com.raven.app.feature.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Design-system gates for the player detail surfaces.
 *
 * - §8.2 information-density budget: video / audio detail pages must render metadata through the
 *   shared `RavenMetadataRow` (≤3 capsules + ≤3 compact detail segments), never as one long
 *   ` · `-joined line.
 * - §8.4 zero-fluff micro copy: no *visible* string in `:feature:player` may read as a gesture
 *   manual ("点击…将…", "长按…排序", …). Accessibility labels stay exempt.
 * - §3 numeric / time text must never be ellipsis-truncated.
 *
 * Pure JVM source scan: no Android runtime, no network.
 */
class RavenPlayerDetailMetadataBudgetTest {

    // ------------------------------------------------------------------ source access

    private fun moduleRoot(): File {
        val candidates = listOf(File("."), File("feature/player"), File("../feature/player"))
        return candidates.firstOrNull { File(it, "src/main/kotlin").isDirectory }
            ?: error("Cannot locate feature/player sources from cwd=${System.getProperty("user.dir")}")
    }

    private fun mainKotlinDir(): File = File(moduleRoot(), "src/main/kotlin")

    private fun sourceOf(fileName: String): String {
        val file = File(mainKotlinDir(), "com/raven/app/feature/player/$fileName")
        check(file.isFile) { "Missing source $fileName (cwd=${System.getProperty("user.dir")})" }
        return file.readText()
    }

    // ------------------------------------------------------------------ §8.2 density budget

    @Test
    fun videoDetailStripRendersThroughUnifiedMetadataBudgetComponent() {
        val source = sourceOf("PlayerDetailSections.kt")
        assertTrue("VideoMetadataStrip must render through RavenMetadataRow", source.contains("RavenMetadataRow("))
        assertTrue(
            "VideoMetadataStrip must use the shared metadata builder",
            source.contains("buildVideoDetailMetadata("),
        )
    }

    @Test
    fun audioWorkStatsRowRendersThroughUnifiedMetadataBudgetComponent() {
        val source = sourceOf("AudioWorkHero.kt")
        assertTrue("AudioWorkStatsRow must render through RavenMetadataRow", source.contains("RavenMetadataRow("))
        assertTrue(
            "AudioWorkStatsRow must use the shared metadata builder",
            source.contains("buildAudioWorkMetadata("),
        )
    }

    @Test
    fun detailMetadataKeepsAtMostThreePillsAndThreeDetailSegments() {
        val source = sourceOf("PlayerDetailMetadata.kt")
        val pillBlocks = balancedBlocks(source, "val pills = buildList {", '{', '}')
        assertEquals("video and audio builders must each declare a capsule list", 2, pillBlocks.size)
        pillBlocks.forEach { block ->
            val capsules = ADD_CALL.findAll(block).count()
            assertTrue("metadata builder declares $capsules capsules, budget is 3", capsules in 1..3)
        }
        val detailBlocks = balancedBlocks(source, "listOfNotNull(", '(', ')')
        assertEquals("video and audio builders must each declare a detail list", 2, detailBlocks.size)
        detailBlocks.forEach { block ->
            val segments = countTopLevelArguments(block)
            assertTrue("metadata builder declares $segments detail segments, budget is 3", segments in 1..3)
        }
    }

    @Test
    fun detailPagesNoLongerJoinMetadataIntoOneDenseLine() {
        val video = sourceOf("PlayerDetailSections.kt")
        assertFalse("video strip must not rebuild the joined metaSummary", video.contains("metaSummary"))
        assertFalse("video strip must not join metadata segments", video.contains("""joinToString(" · ")"""))
        val audio = sourceOf("AudioWorkHero.kt")
        assertFalse("audio stats must not rebuild the joined statParts", audio.contains("statParts"))
        assertFalse("audio stats must not join metadata segments", audio.contains("""joinToString(" · ")"""))
        val layer = sourceOf("PlayerDetailMetadata.kt")
        assertFalse("metadata layer must not join segments into one dense line", layer.contains("""joinToString(" · ")"""))
    }

    // ------------------------------------------------------------------ §8.4 zero-fluff copy

    @Test
    fun playerModuleHasNoVisibleGestureInstructionCopy() {
        val violations = mutableListOf<String>()
        mainKotlinDir().walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .forEach { file ->
                val clean = stripComments(file.readText())
                val accessibility = accessibilityRegions(clean)
                STRING_LITERAL.findAll(clean).forEach literal@{ match ->
                    val start = match.range.first
                    if (accessibility.any { start in it }) return@literal
                    val literal = match.groupValues[1]
                    INSTRUCTION_WITH_OUTCOME.find(literal)?.let {
                        violations += "${file.name}: '$literal' matched outcome marker '$it'"
                    }
                    INSTRUCTION_WITH_ACTION.find(literal)?.let {
                        violations += "${file.name}: '$literal' matched action '$it'"
                    }
                }
            }
        assertTrue(
            "Visible gesture instructions found:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    // ------------------------------------------------------------------ §3 numeric truncation

    @Test
    fun numericAndTimeMetadataIsNeverEllipsisTruncated() {
        val numericTextMarkers = mapOf(
            "AudioPlaybackPanel.kt" to listOf("text = panel.statusLine"),
            "AudioQuickControlSheet.kt" to listOf("text = state.quickStatusLine()"),
            "AudioTrackList.kt" to listOf("text = positionLabel", "text = folder"),
            "AudioWorkDetailSections.kt" to listOf("text = meta"),
            "DlsiteDetailOverview.kt" to listOf("text = listOfNotNull(circle", "text = value", "text = label"),
            "DlsiteDetailSheet.kt" to listOf("text = productUrl"),
            "PlayerDetailRows.kt" to listOf("text = bookmark.label.ifBlank", "text = detail"),
            "PlayerQuickActionTile.kt" to listOf("text = badge"),
            "PlayerSpeedIndicator.kt" to listOf("text = if (isLockedSpeed)"),
            "PlayerTimelineActions.kt" to listOf("text = if (fits) fullTime else elapsed"),
        )
        numericTextMarkers.forEach { (fileName, markers) ->
            val source = sourceOf(fileName)
            markers.forEach { marker ->
                val blocks = textCallsContaining(source, marker)
                assertTrue("$fileName no longer renders '$marker'", blocks.isNotEmpty())
                blocks.forEach { block ->
                    assertFalse(
                        "$fileName must not ellipsis-truncate the numeric/time text '$marker'",
                        block.contains("TextOverflow.Ellipsis"),
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------ parsing helpers

    /** Content of every balanced block that starts at an occurrence of [anchor]. */
    private fun balancedBlocks(source: String, anchor: String, open: Char, close: Char): List<String> {
        val blocks = mutableListOf<String>()
        var from = 0
        while (true) {
            val anchorIndex = source.indexOf(anchor, from)
            if (anchorIndex < 0) break
            val openIndex = source.indexOf(open, anchorIndex)
            check(openIndex >= 0) { "No '$open' after '$anchor'" }
            var depth = 0
            var index = openIndex
            var inString = false
            while (index < source.length) {
                val c = source[index]
                if (inString) {
                    if (c == '\\') index++ else if (c == '"') inString = false
                } else if (c == '"') {
                    inString = true
                } else if (c == open) {
                    depth++
                } else if (c == close) {
                    depth--
                    if (depth == 0) {
                        blocks += source.substring(openIndex + 1, index)
                        break
                    }
                }
                index++
            }
            from = anchorIndex + anchor.length
        }
        return blocks
    }

    /** Every `Text( … )` call that contains [marker] as its `text = …` argument. */
    private fun textCallsContaining(source: String, marker: String): List<String> {
        val blocks = mutableListOf<String>()
        var from = 0
        while (true) {
            val markerIndex = source.indexOf(marker, from)
            if (markerIndex < 0) break
            val callStart = source.lastIndexOf("Text(", markerIndex)
            check(callStart >= 0) { "No enclosing Text( for '$marker'" }
            blocks += balancedContent(source.substring(callStart), "Text(", '(', ')')
            from = markerIndex + marker.length
        }
        return blocks
    }

    /** Content between the first [open] at/after [anchor] and its matching [close]. */
    private fun balancedContent(source: String, anchor: String, open: Char, close: Char): String {
        val anchorIndex = source.indexOf(anchor)
        check(anchorIndex >= 0) { "Anchor '$anchor' not found" }
        val from = source.indexOf(open, anchorIndex)
        check(from >= 0) { "No '$open' after '$anchor'" }
        var depth = 0
        var index = from
        var inString = false
        while (index < source.length) {
            val c = source[index]
            if (inString) {
                if (c == '\\') index++ else if (c == '"') inString = false
            } else if (c == '"') {
                inString = true
            } else if (c == open) {
                depth++
            } else if (c == close) {
                depth--
                if (depth == 0) return source.substring(from + 1, index)
            }
            index++
        }
        error("Unbalanced '$open' after '$anchor'")
    }

    /** Number of arguments in a call body, ignoring nested calls and commas inside strings. */
    private fun countTopLevelArguments(inner: String): Int {
        var depth = 0
        var commas = 0
        var index = 0
        var inString = false
        while (index < inner.length) {
            val c = inner[index]
            if (inString) {
                if (c == '\\') index++ else if (c == '"') inString = false
            } else if (c == '"') {
                inString = true
            } else if (c == '(' || c == '[' || c == '{') {
                depth++
            } else if (c == ')' || c == ']' || c == '}') {
                depth--
            } else if (c == ',' && depth == 0) {
                commas++
            }
            index++
        }
        return commas + 1
    }

    /** Removes line and block comments while keeping string literals intact. */
    private fun stripComments(source: String): String {
        val out = StringBuilder(source.length)
        var index = 0
        var inString = false
        var inLineComment = false
        var inBlockComment = false
        while (index < source.length) {
            val c = source[index]
            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false
                    out.append(c)
                }
                index++
            } else if (inBlockComment) {
                if (c == '*' && index + 1 < source.length && source[index + 1] == '/') {
                    inBlockComment = false
                    index += 2
                } else {
                    index++
                }
            } else if (inString) {
                out.append(c)
                if (c == '\\' && index + 1 < source.length) {
                    out.append(source[index + 1])
                    index += 2
                } else {
                    if (c == '"') inString = false
                    index++
                }
            } else if (c == '/' && index + 1 < source.length && source[index + 1] == '/') {
                inLineComment = true
                index += 2
            } else if (c == '/' && index + 1 < source.length && source[index + 1] == '*') {
                inBlockComment = true
                index += 2
            } else {
                out.append(c)
                if (c == '"') inString = true
                index++
            }
        }
        return out.toString()
    }

    /** Ranges covered by accessibility assignments (they are allowed to describe gestures). */
    private fun accessibilityRegions(source: String): List<IntRange> {
        val regions = mutableListOf<IntRange>()
        ACCESSIBILITY_ASSIGNMENT.findAll(source).forEach { match ->
            var start = match.range.last + 1
            while (start < source.length && source[start].isWhitespace()) start++
            regions += match.range.first..valueExpressionEnd(source, start)
        }
        return regions
    }

    /** End of the value expression that starts at [start] (statement level). */
    private fun valueExpressionEnd(source: String, start: Int): Int {
        var depth = 0
        var index = start
        var inString = false
        while (index < source.length) {
            val c = source[index]
            if (inString) {
                if (c == '\\') index++ else if (c == '"') inString = false
            } else if (c == '"') {
                inString = true
            } else if (c == '(' || c == '[' || c == '{') {
                depth++
            } else if (c == ')' || c == ']' || c == '}') {
                if (depth == 0) return index
                depth--
            } else if (c == ',' && depth == 0) {
                return index
            }
            index++
        }
        return source.length
    }

    private companion object {
        /** Gesture verbs that must not introduce a visible operation manual. */
        const val GESTURE_VERB =
            "(点击|长按|轻点|点按|双击|滑动|拖动|上滑|下拉|横滑|左滑|右滑|捏合|按住|左右)"

        /** Gesture verb followed by a consequence marker ("点击…将…", "拖动后…"). */
        val INSTRUCTION_WITH_OUTCOME = Regex(GESTURE_VERB + "[^。；;]{0,14}?(将|会|后|即可|供)")

        /** Gesture verb directly followed by an operation ("长按…排序", "点按取消"). */
        val INSTRUCTION_WITH_ACTION = Regex(
            GESTURE_VERB + "\\s{0,2}(切换|排序|删除|取消|跳转|调档|锁定|打开|关闭|保存|复制|退出|分享|收藏|全屏)"
        )

        val ACCESSIBILITY_ASSIGNMENT = Regex("(contentDescription|onClickLabel)\\s*=")

        val STRING_LITERAL = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")

        val ADD_CALL = Regex("(?<![\\w.])add\\(")
    }
}
