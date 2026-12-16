package com.raven.app.feature.reader

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DESIGN_SYSTEM v3.2 gates for the gallery detail page (:feature:reader).
 *
 * - §8.3 action grading: the primary action row keeps at most five equal-weight slots; the export
 *   and shelf entries live in the 「更多操作」 sheet instead of the first screen.
 * - §8.2 information density: the hero metadata row renders through the shared `RavenMetadataRow`
 *   (≤3 capsules + ≤3 compact segments), never as a pill wall, and keeps every fact.
 * - §8.4 zero-fluff copy: no *visible* string may read as a gesture manual. Two exemptions are
 *   structural: accessibility labels, and the one-off onboarding tutorial dialog (explaining a
 *   gesture is its whole point). One literal stays allowlisted: the empty state where the long
 *   press is the only way to create an annotation.
 * - §3 numeric truncation: numeric / time text is never ellipsis-truncated.
 *
 * Pure JVM source scan: no Android runtime, no network, no Compose context. The primary action
 * row is produced by a @Composable builder, which a plain JVM test cannot invoke, so the budget
 * is asserted against the source that produces it.
 */
class RavenGalleryDetailActionBudgetTest {

    // ------------------------------------------------------------------ source access

    private fun moduleRoot(): File {
        val candidates = listOf(File("."), File("feature/reader"), File("../feature/reader"))
        return candidates.firstOrNull { File(it, "src/main/kotlin").isDirectory }
            ?: error("Cannot locate feature/reader sources from cwd=${System.getProperty("user.dir")}")
    }

    private fun mainKotlinDir(): File = File(moduleRoot(), "src/main/kotlin")

    private fun sourceOf(relativePath: String): String {
        val file = File(mainKotlinDir(), relativePath)
        check(file.isFile) { "Missing source $relativePath (cwd=${System.getProperty("user.dir")})" }
        return file.readText()
    }

    private fun readerSource(fileName: String): String =
        sourceOf("com/raven/app/feature/reader/$fileName")

    private fun readerSources(): List<File> =
        mainKotlinDir().walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .toList()

    // ------------------------------------------------------------------ §8.3 action grading

    /** One detail-page form and the number of equal-weight slots its primary row may carry. */
    private data class FormSlots(
        val label: String,
        val hasSecondary: Boolean,
        val hasDownload: Boolean,
        val expected: Int,
    )

    @Test
    fun primaryActionRowKeepsFiveSlotsAtMostInEveryForm() {
        val body = primaryActionBody(readerSource("GalleryHeroCollection.kt"))
        val insertions = SLOT_INSERT.findAll(body).count()
        val conditional = CONDITIONAL_SLOT_INSERT.findAll(body).count()
        val unconditional = insertions - conditional

        assertEquals("the primary action row must keep at most five equal-weight slots", 5, insertions)
        assertEquals("收藏 / 点赞 / 更多 are always present", 3, unconditional)
        assertEquals("追更·稍后看 / 离线 are the two conditional slots", 2, conditional)

        FORM_SLOTS.forEach { form ->
            assertEquals(
                "${form.label} 形态的主栏项数必须为 ${form.expected}",
                form.expected,
                unconditional + (if (form.hasSecondary) 1 else 0) + (if (form.hasDownload) 1 else 0),
            )
        }
    }

    @Test
    fun primaryActionRowNoLongerCarriesExportOrShelf() {
        val code = stripComments(readerSource("GalleryHeroCollection.kt"))
        assertFalse("导出 CBZ 入口已收敛进「更多操作」", code.contains("导出 CBZ"))
        assertFalse("导出 CBZ 槽位已收敛进「更多操作」", code.contains("export_cbz"))
        assertFalse("片单槽位已收敛进「更多操作」", code.contains("GALLERY_ACTION_SHELF_PICKER"))
        assertFalse("主栏不再接管导出回调", code.contains("onExportCbz"))
        assertFalse("主栏不再接管片单回调", code.contains("onOpenShelfPicker"))
    }

    @Test
    fun moreActionsSheetKeepsExportAndShelfReachable() {
        val sheet = readerSource("GalleryMoreActionsSheet.kt")
        assertTrue("「更多操作」必须保留导出 CBZ", sheet.contains("导出 CBZ"))
        assertTrue("「更多操作」必须保留片单入口", sheet.contains("加入片单"))
        assertFalse("片单不再按主栏位置条件显示", sheet.contains("shelfInPrimaryBar"))
        assertFalse("导出不再按主栏位置条件显示", sheet.contains("exportInPrimaryBar"))

        val sharing = readerSource("GalleryHeroSharing.kt")
        assertTrue("「更多操作」必须继续回传导出回调", sharing.contains("onExportCbz = onExportCbz"))
        assertTrue("「更多操作」必须继续回传片单回调", sharing.contains("onOpenShelfPicker = onOpenShelfPicker"))
        assertTrue("主操作栏必须保留「更多」入口", sharing.contains("onOpenMore"))
    }

    // ------------------------------------------------------------------ §8.2 metadata density

    @Test
    fun heroMetadataRendersThroughSharedMetadataRow() {
        val source = readerSource("GalleryHeroMetadata.kt")
        assertTrue("GalleryFacts must render through RavenMetadataRow", source.contains("RavenMetadataRow("))
        assertTrue("GalleryFacts must build RavenMetadataPill capsules", source.contains("RavenMetadataPill("))
        assertFalse("the old pill wall must be gone", source.contains("RavenStatusPill("))
        assertFalse("the old FlowRow pill wall must be gone", source.contains("FlowRow("))
    }

    @Test
    fun heroMetadataKeepsEveryFactWithinTheBudget() {
        val source = readerSource("GalleryHeroMetadata.kt")
        listOf(
            "siteDisplayName" to "站点名",
            "isOfflineComplete" to "已离线",
            "DownloadStatus.DOWNLOADING" to "下载中",
            "pageCount" to "页数",
            "ratingVal" to "评分",
            "languageVal" to "语言",
            "dateLabelVal" to "日期",
            "sizeLabelVal" to "大小",
        ).forEach { (marker, label) ->
            assertTrue("Hero 元数据不得丢失「$label」", source.contains(marker))
        }

        val details = balancedContent(source, "val details = listOfNotNull(", '(', ')')
        assertTrue(
            "紧凑文本段必须 ≤ 3（语言 > 日期 > 大小）",
            countTopLevelArguments(details) <= 3,
        )

        val siteIndex = source.indexOf("text = uiState.siteDisplayName")
        val ratingIndex = source.indexOf("String.format(Locale.US")
        assertTrue("站点名必须是第一枚胶囊", siteIndex >= 0 && ratingIndex > siteIndex)
    }

    // ------------------------------------------------------------------ §8.4 zero-fluff copy

    @Test
    fun readerModuleHasNoVisibleGestureInstructionCopy() {
        val violations = mutableListOf<String>()
        readerSources().forEach { file ->
            val clean = stripComments(file.readText())
            val exempt = accessibilityRegions(clean) + guideStepRegions(clean)
            STRING_LITERAL.findAll(clean).forEach literal@{ match ->
                if (exempt.any { match.range.first in it }) return@literal
                val literal = match.groupValues[1]
                if (isAllowedOneOff(file.name, literal)) return@literal
                val combo = GESTURE_COMBO.find(literal)
                if (combo != null && combo.groupValues[1] != combo.groupValues[2]) {
                    violations += "${file.name}: '$literal' chains gestures " +
                        "'${combo.groupValues[1]}' + '${combo.groupValues[2]}'"
                }
                GESTURE_WITH_OUTCOME.find(literal)?.let {
                    violations += "${file.name}: '$literal' reads as an instruction '$it'"
                }
                GESTURE_WITH_ACTION.find(literal)?.let {
                    violations += "${file.name}: '$literal' reads as an instruction '$it'"
                }
            }
        }
        assertTrue(
            "Visible gesture instructions found:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun readerModuleHasNoInstructionalHeaderSubtitles() {
        val violations = mutableListOf<String>()
        readerSources().forEach { file ->
            val clean = stripComments(file.readText())
            SLOT_ASSIGNMENT.findAll(clean).forEach { match ->
                val literal = match.groupValues[2]
                INSTRUCTIONAL_PHRASES.firstOrNull { literal.contains(it) }?.let { phrase ->
                    violations += "${file.name}: ${match.value.trim()} [$phrase]"
                }
            }
        }
        assertTrue(
            "Instructional operation manuals in header slots are forbidden by v3.2 8.4:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    // ------------------------------------------------------------------ §3 numeric truncation

    @Test
    fun numericAndTimeMetadataIsNeverEllipsisTruncated() {
        val numericTextMarkers = mapOf(
            "GalleryChapterTile.kt" to listOf("text = progressLabel"),
            "GalleryDetailPanels.kt" to listOf("text = exportText"),
            "RavenDetailActionBar.kt" to listOf("text = label"),
            "ReaderMorphGroupedRow.kt" to listOf("text = subtitle"),
            "ReaderQueueSheets.kt" to listOf("text = \"队列下一项"),
            "ReaderToolbarButtons.kt" to listOf("text = label"),
            "ReaderStatusBar.kt" to listOf("text = clockText", "text = RavenFormatters.formatPageProgress"),
            "ReaderPageSlider.kt" to listOf("text = currentPage.toString()", "text = totalPages.toString()"),
        )
        numericTextMarkers.forEach { (fileName, markers) ->
            val source = if (fileName == "RavenDetailActionBar.kt") {
                val components = "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/component"
                moduleRoot().resolve("../../$components/$fileName").readText()
            } else readerSource(fileName)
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

    /** Body of the `buildList { … }` block that produces the primary action items. */
    private fun primaryActionBody(source: String): String = balancedContent(
        source,
        "= buildList {",
        '{',
        '}',
        source.indexOf("internal fun buildGalleryPrimaryActionItems("),
    )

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
    private fun balancedContent(
        source: String,
        anchor: String,
        open: Char,
        close: Char,
        from: Int = 0,
    ): String {
        val anchorIndex = source.indexOf(anchor, from)
        check(anchorIndex >= 0) { "Anchor '$anchor' not found" }
        val start = source.indexOf(open, anchorIndex)
        check(start >= 0) { "No '$open' after '$anchor'" }
        var depth = 0
        var index = start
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
                if (depth == 0) return source.substring(start + 1, index)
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
                if (!inner.substring(index + 1).isBlank()) commas++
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

    /**
     * Ranges covered by an onboarding guide step: explaining a gesture is the point of the
     * dismissible first-run guide, not a permanent operation manual.
     */
    private fun guideStepRegions(source: String): List<IntRange> {
        val regions = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val index = source.indexOf(GUIDE_STEP_CALL, from)
            if (index < 0) break
            val open = source.indexOf('(', index)
            regions += index..matchingParen(source, open)
            from = index + GUIDE_STEP_CALL.length
        }
        return regions
    }

    /** Index of the parenthesis matching the one at [openIndex]. */
    private fun matchingParen(source: String, openIndex: Int): Int {
        var depth = 0
        var index = openIndex
        var inString = false
        while (index < source.length) {
            val c = source[index]
            if (inString) {
                if (c == '\\') index++ else if (c == '"') inString = false
            } else if (c == '"') {
                inString = true
            } else if (c == '(') {
                depth++
            } else if (c == ')') {
                depth--
                if (depth == 0) return index
            }
            index++
        }
        return source.length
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

    /** One-off explanations that stay: the gesture itself is the only affordance there. */
    private fun isAllowedOneOff(fileName: String, literal: String): Boolean =
        ALLOWED_ONE_OFF_EXPLANATIONS.any { it.fileName == fileName && literal.contains(it.marker) }

    private companion object {
        /** 追更 / 视频 互斥（同一 when 的不同分支），因此两种形态同为 5 项。 */
        val FORM_SLOTS = listOf(
            FormSlots(label = "追更", hasSecondary = true, hasDownload = true, expected = 5),
            FormSlots(label = "视频", hasSecondary = true, hasDownload = true, expected = 5),
            FormSlots(label = "其它", hasSecondary = false, hasDownload = true, expected = 4),
            FormSlots(label = "本地", hasSecondary = false, hasDownload = false, expected = 3),
        )

        data class AllowedCopy(val fileName: String, val marker: String, val reason: String)

        val ALLOWED_ONE_OFF_EXPLANATIONS = listOf(
            AllowedCopy(
                fileName = "NovelAnnotationSheets.kt",
                marker = "长按正文段落即可添加书签、高亮或笔记",
                reason = "书签与笔记空状态：长按是新增标注的唯一入口，必须保留手势词",
            ),
        )

        /** Gesture verbs that must not introduce a visible operation manual. */
        const val GESTURE_VERB =
            "点击|长按|轻点|点按|双击|滑动|拖动|上滑|下拉|横滑|左滑|右滑|捏合|按住|短按|轻触"

        /** Two different gestures inside one string: the signature of an operation manual. */
        val GESTURE_COMBO = Regex("($GESTURE_VERB)[^\"]{0,28}?($GESTURE_VERB)")

        /** Gesture verb followed by a consequence marker ("轻点…即可", "长按…将…"). */
        val GESTURE_WITH_OUTCOME = Regex("($GESTURE_VERB)[^。；;]{0,14}?(将|会|后|即可|供)")

        /** Gesture verb directly followed by an operation ("点击…展开", "长按…直达"). */
        val GESTURE_WITH_ACTION = Regex(
            "($GESTURE_VERB)\\s{0,2}(切换|排序|删除|取消|跳转|直达|调档|锁定|打开|关闭|保存|复制|退出|分享|收藏|全屏|阅读|展开|进入)"
        )

        /** §8.4 phrases that must never sit in a persistent header / sheet subtitle slot. */
        val INSTRUCTIONAL_PHRASES = listOf(
            "点击直达",
            "点击跳转",
            "点击直接",
            "长按看",
            "轻点切换",
            "长按拖动",
            "右侧删除",
            "点击切换",
            "长按直达",
            "短按翻页",
            "点击展开",
            "轻点即可",
            "点击即可",
            "长按即可",
            "双击即",
        )

        val ACCESSIBILITY_ASSIGNMENT = Regex("(contentDescription|onClickLabel|onLongClickLabel)\\s*=")

        /** Onboarding guide step: the one place where describing a gesture is the point. */
        const val GUIDE_STEP_CALL = "RavenTutorialStep("

        val SLOT_ASSIGNMENT = Regex("(subtitle|selectHint|hint)\\s*=\\s*\"([^\"]*)\"")

        val STRING_LITERAL = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")

        val SLOT_INSERT = Regex("(?<![\\w.])add\\(")

        val CONDITIONAL_SLOT_INSERT = Regex("\\?\\.let\\s*\\{\\s*add\\(")
    }
}
