package com.raven.app.feature.reader.novel

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DESIGN_SYSTEM v4.0: long-form reading copy caps its line measure at 65ch on wide screens.
 *
 * Pure JVM source scan: the reader bodies are @Composable functions that a plain JVM test cannot
 * invoke, so the width constraint is asserted against the source that produces it.
 */
class NovelReaderMeasureTest {

    private fun moduleRoot(): File {
        val candidates = listOf(File("."), File("feature/reader"), File("../feature/reader"))
        return candidates.firstOrNull { File(it, "src/main/kotlin").isDirectory }
            ?: error("Cannot locate feature/reader sources from cwd=${System.getProperty("user.dir")}")
    }

    private fun novelSource(fileName: String): String {
        val file = File(moduleRoot(), "src/main/kotlin/com/raven/app/feature/reader/novel/$fileName")
        check(file.isFile) { "Missing source $fileName" }
        return file.readText()
    }

    @Test
    fun scrollNovelBodyCapsLineMeasureAtLongformWidth() {
        val source = novelSource("NovelScrollContentView.kt")
        assertTrue("scroll reader must import RAVEN_LONGFORM_MAX_WIDTH", source.contains("RAVEN_LONGFORM_MAX_WIDTH"))
        assertTrue(
            "scroll reader LazyColumn must cap width with widthIn(max = RAVEN_LONGFORM_MAX_WIDTH)",
            source.contains(".widthIn(max = RAVEN_LONGFORM_MAX_WIDTH)"),
        )
        assertTrue("scroll reader must fill the capped measure", source.contains(".fillMaxWidth()"))
        assertTrue("scroll reader must center the capped column", source.contains("Alignment.TopCenter"))
    }

    @Test
    fun pagedNovelBodyPaginatesAgainstTheCappedMeasure() {
        val source = novelSource("NovelPagedView.kt")
        assertTrue(
            "paged reader must clamp page width before computing charsPerLine",
            source.contains("maxWidth.coerceAtMost(RAVEN_LONGFORM_MAX_WIDTH)"),
        )
        assertTrue(
            "paged reader page body must cap width with widthIn(max = RAVEN_LONGFORM_MAX_WIDTH)",
            source.contains(".widthIn(max = RAVEN_LONGFORM_MAX_WIDTH)"),
        )
        assertTrue("paged reader must fill the capped measure", source.contains(".fillMaxWidth()"))
        assertTrue("paged reader must center the capped column", source.contains("Alignment.TopCenter"))
    }
}