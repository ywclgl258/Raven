package com.raven.app.core.designsystem

import com.raven.app.core.designsystem.component.RAVEN_DETAIL_ACTION_MAX_SLOTS
import com.raven.app.core.designsystem.component.RAVEN_METADATA_MAX_DETAILS
import com.raven.app.core.designsystem.component.RAVEN_METADATA_MAX_PILLS
import com.raven.app.core.designsystem.component.RavenMetadataPill
import com.raven.app.core.designsystem.component.buildBoundedMetadataLine
import com.raven.app.core.designsystem.component.buildMetadataDetailText
import com.raven.app.core.designsystem.component.selectMetadataPills
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Locks the DESIGN_SYSTEM v3.2 §8.2 / §8.3 information-density budgets:
 * detail action bar slot cap, shared metadata row capsule/segment budgets, media card metadata
 * line segment cap, and the grouped-row subtitle line default.
 */
class RavenMetadataBudgetTest {
    @Test
    fun detailActionBarKeepsAtMostFiveEqualWeightSlots() {
        assertEquals(5, RAVEN_DETAIL_ACTION_MAX_SLOTS)
    }

    @Test
    fun metadataRowCapsPillsAndCompactSegments() {
        assertEquals(3, RAVEN_METADATA_MAX_PILLS)
        assertEquals(3, RAVEN_METADATA_MAX_DETAILS)
    }

    @Test
    fun metadataRowDefaultsReferenceTheBudgetConstants() {
        val source = designSystemSource("component/RavenMetadataRow.kt")
        assertTrue(
            "RavenMetadataRow must default maxPills to RAVEN_METADATA_MAX_PILLS",
            source.contains("maxPills: Int = RAVEN_METADATA_MAX_PILLS"),
        )
        assertTrue(
            "RavenMetadataRow must default maxDetails to RAVEN_METADATA_MAX_DETAILS",
            source.contains("maxDetails: Int = RAVEN_METADATA_MAX_DETAILS"),
        )
    }

    @Test
    fun mediaCardMetadataLineKeepsAtMostTwoSegments() {
        assertEquals("站点 · 类型", buildBoundedMetadataLine("站点 · 类型 · 相对时间"))
        assertEquals("单段", buildBoundedMetadataLine("单段"))
        assertEquals("", buildBoundedMetadataLine(""))
        assertNull(buildBoundedMetadataLine(null))
    }

    @Test
    fun mediaCardMetadataLineNormalizesSeparatorSpacing() {
        assertEquals("站点 · 类型", buildBoundedMetadataLine("站点 · 类型"))
        assertEquals("站点 · 类型", buildBoundedMetadataLine("站点 · 类型 · 相对时间"))
    }

    @Test
    fun mediaCardMetadataLineKeepsMiddleDotEmbeddedInALabel() {
        assertEquals("同人志·汉化 · 类型", buildBoundedMetadataLine("同人志·汉化 · 类型"))
        assertEquals("同人志·汉化", buildBoundedMetadataLine("同人志·汉化"))
    }

    @Test
    fun metadataRowKeepsCapsuleBudgetAndDegradesOverflowToText() {
        val pills = listOf(
            RavenMetadataPill("HD"),
            RavenMetadataPill("VIP"),
            RavenMetadataPill("4K"),
            RavenMetadataPill("会员"),
        )
        assertEquals(listOf("HD", "VIP", "4K"), selectMetadataPills(pills, 3).map { it.text })
        assertEquals(
            "站点 · 类型 · 会员",
            buildMetadataDetailText(pills, listOf("站点", "类型"), maxPills = 3, maxDetails = 3),
        )
    }

    @Test
    fun expandableSectionSubtitleDefaultsToTwoLines() {
        val source = designSystemSource("component/RavenExpandableSection.kt")
        assertTrue(
            "RavenExpandableSection must default subtitleMaxLines to 2",
            source.contains("subtitleMaxLines: Int = 2"),
        )
    }

    private fun designSystemSource(relativePath: String): String =
        File(resolveRepoRoot(), "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/$relativePath")
            .readText()

    private fun resolveRepoRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "core/designsystem").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Unable to resolve Raven repository root from ${System.getProperty("user.dir")}")
    }
}
