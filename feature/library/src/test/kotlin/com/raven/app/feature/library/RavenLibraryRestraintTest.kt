package com.raven.app.feature.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Locks the DESIGN_SYSTEM v3.2 restraint rules for `:feature:library`:
 * §8.2 media card metadata segment cap and single top banner, §3 no ellipsis truncation of
 * numeric / time / count readouts, §8.4 no permanent operation manual in resident copy.
 */
class RavenLibraryRestraintTest {
    @Test
    fun favoriteWaterfallCardMetadataUsesAtMostTwoSegments() {
        val source = librarySource("FavoriteWaterfallCards.kt")
        val literals = SUBTITLE_OVERRIDE_PATTERN.findAll(source)
            .map { it.groupValues[1] }
            .toList()
        assertTrue("Expected a subtitleOverride literal in FavoriteWaterfallCards.kt", literals.isNotEmpty())
        literals.forEach { literal ->
            val segments = literal.split(METADATA_SEPARATOR)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            assertTrue(
                "Media card metadata must stay within 2 segments (§8.2), found ${segments.size} in \"$literal\"",
                segments.size <= 2,
            )
        }
    }

    @Test
    fun downloadsTopBannerSlotRendersAtMostOneBanner() {
        val source = librarySource("DownloadCollectionHeaders.kt")
        assertEquals(
            "Every download top banner must be arbitrated by a single RavenTopBannerSlot",
            1,
            Regex("RavenTopBannerSlot\\s*\\(").findAll(source).count(),
        )
        val bannerHeaderKeys = BANNER_HEADER_PATTERN.findAll(source)
            .map { it.groupValues[1] }
            .toList()
        assertEquals(
            "Only one banner header may be emitted per download page (§8.2), found $bannerHeaderKeys",
            1,
            bannerHeaderKeys.size,
        )
        LEGACY_BANNER_HEADER_KEYS.forEach { legacyKey ->
            assertFalse(
                "Legacy independent banner header \"$legacyKey\" must go through RavenTopBannerSlot",
                source.contains("header(\"$legacyKey\")"),
            )
        }
    }

    @Test
    fun libraryNumericReadoutsAreNeverEllipsized() {
        NUMERIC_READOUT_ANCHORS.forEach { (fileName, anchors) ->
            val blocks = textCallBlocks(librarySource(fileName))
            anchors.forEach { anchor ->
                val matched = blocks.filter { it.contains(anchor) }
                assertTrue(
                    "Expected a Text block containing \"$anchor\" in $fileName",
                    matched.isNotEmpty(),
                )
                matched.forEach { block ->
                    assertFalse(
                        "$fileName must not ellipsize the numeric readout \"$anchor\" (§3)",
                        block.contains("TextOverflow.Ellipsis"),
                    )
                }
            }
        }
    }

    @Test
    fun libraryGroupedRowUsesFontScaleAwareValueWidth() {
        val source = librarySource("LibraryGroupedRow.kt")
        assertTrue(
            "The grouped row must derive its value width from the font scale (§3)",
            source.contains("resolveLibraryGroupedRowValueMaxWidthDp"),
        )
        assertTrue(
            "The grouped row must fold an over-wide readout into the label column (§3)",
            source.contains("shouldStackLibraryGroupedRowValue"),
        )
        assertFalse(
            "The grouped row must not cap the numeric readout at a fixed width (§3)",
            source.contains("widthIn(max = 148.dp)"),
        )
    }

    @Test
    fun libraryResidentCopyHasNoOperationManual() {
        val shelfList = librarySource("LibraryHubShelfList.kt")
        assertFalse(
            "The watch-later empty state must state a fact, not an operation manual (§8.4)",
            shelfList.contains("轻点") || shelfList.contains("长按"),
        )
        val smartShelf = librarySource("SmartShelfTagFilters.kt")
        assertFalse(
            "The frequent tag caption must state a fact, not an operation manual (§8.4)",
            smartShelf.contains("轻点") || smartShelf.contains("长按"),
        )
        assertTrue(
            "The frequent tag caption must stay a short resident label (§8.4)",
            smartShelf.contains("text = \"高频标签快选\""),
        )
    }

    private fun librarySource(fileName: String): String =
        File(resolveRepoRoot(), "$LIBRARY_SOURCE_DIR/$fileName").readText()

    /** Extracts every `Text(` call block, skipping string literals, char literals and comments. */
    private fun textCallBlocks(source: String): List<String> {
        val blocks = mutableListOf<String>()
        var index = 0
        while (index < source.length) {
            val char = source[index]
            when {
                char == '"' -> index = skipQuoted(source, index, '"')
                char == '\'' -> index = skipQuoted(source, index, '\'')
                source.startsWith("//", index) ->
                    index = source.indexOf('\n', index).let { if (it < 0) source.length else it }
                source.startsWith("/*", index) -> {
                    val end = source.indexOf("*/", index + 2)
                    index = if (end < 0) source.length else end + 2
                }
                source.startsWith("Text(", index) &&
                    !isIdentifierChar(if (index > 0) source[index - 1] else null) -> {
                    val close = matchingParen(source, index + 4)
                    if (close < 0) {
                        index += 5
                    } else {
                        blocks += source.substring(index, close + 1)
                        index = close + 1
                    }
                }
                else -> index++
            }
        }
        return blocks
    }

    private fun skipQuoted(source: String, start: Int, quote: Char): Int {
        if (quote == '"' && source.startsWith("\"\"\"", start)) {
            val end = source.indexOf("\"\"\"", start + 3)
            return if (end < 0) source.length else end + 3
        }
        var index = start + 1
        while (index < source.length) {
            val char = source[index]
            if (char == '\\') {
                index += 2
            } else if (char == quote) {
                return index + 1
            } else {
                index++
            }
        }
        return source.length
    }

    private fun matchingParen(source: String, openIndex: Int): Int {
        var depth = 0
        var index = openIndex
        while (index < source.length) {
            val char = source[index]
            when {
                char == '"' -> index = skipQuoted(source, index, '"')
                char == '\'' -> index = skipQuoted(source, index, '\'')
                char == '(' -> {
                    depth++
                    index++
                }
                char == ')' -> {
                    depth--
                    if (depth == 0) return index
                    index++
                }
                else -> index++
            }
        }
        return -1
    }

    private fun isIdentifierChar(char: Char?): Boolean =
        char != null && (char.isLetterOrDigit() || char == '_')

    private fun resolveRepoRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "feature/library").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Unable to resolve Raven repository root from ${System.getProperty("user.dir")}")
    }

    private companion object {
        const val LIBRARY_SOURCE_DIR = "feature/library/src/main/kotlin/com/raven/app/feature/library"
        const val METADATA_SEPARATOR = " \u00B7 "
        val SUBTITLE_OVERRIDE_PATTERN = Regex("subtitleOverride\\s*=\\s*\"([^\"]*)\"")
        val BANNER_HEADER_PATTERN = Regex("header\\(\"([^\"]*banner[^\"]*)\"")
        val LEGACY_BANNER_HEADER_KEYS = listOf(
            "dl_net_offline",
            "dl_net_metered",
            "dl_batch_banner",
            "dl_upscale_banner",
        )
        val NUMERIC_READOUT_ANCHORS = mapOf(
            "LibraryGroupedRow.kt" to listOf("text = value,"),
            "DownloadLayoutSheet.kt" to listOf("section.items.size"),
            "DownloadGroupManager.kt" to listOf("group.itemCount"),
            "DownloadItemCard.kt" to listOf("text = detailLine,"),
            "DownloadPosterDetails.kt" to listOf("text = detailLine,"),
            "DownloadsControls.kt" to listOf("text = summaryText,"),
            "FavoriteShortWaterfallCard.kt" to listOf("formatRelativeTime(fav.addedAt)"),
            "FavoritesListRows.kt" to listOf("formatRelativeTime(fav.addedAt)"),
            "LocalLibraryLayout.kt" to listOf("text = capacitySummary,"),
            "ProfileActivityCards.kt" to listOf("text = entry.resumeLabel,"),
            "ProfileHeroCard.kt" to listOf("text = hero.resumeCaption,"),
            "StatsOverview.kt" to listOf("text = value,", "text = caption,"),
            "StatsSiteActivity.kt" to listOf("stat.watchedCount"),
        )
    }
}
