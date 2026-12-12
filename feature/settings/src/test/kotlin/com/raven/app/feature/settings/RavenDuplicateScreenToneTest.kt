package com.raven.app.feature.settings

import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.media.storage.DuplicateCopy
import com.raven.app.core.media.storage.DuplicateGroup
import com.raven.app.core.media.storage.DuplicateScanReport
import com.raven.app.core.media.storage.DuplicateSource
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Locks the DESIGN_SYSTEM v3.2 restraint rules for the duplicate scanner screen:
 * §8.2 concurrent semantic status containers stay inside the per-screen budget while error
 * states keep their semantic color, and §3 numbers are never clipped by the byte counter.
 */
class RavenDuplicateScreenToneTest {
    @Test
    fun duplicateScreenKeepsSemanticContainersWithinBudget() {
        duplicateStates().forEach { uiState ->
            val tones = duplicateScreenTones(uiState)
            val resolved = tones.map { resolveStatusTone(it, tones) }.filter { it.isSemantic() }.toSet()
            assertTrue("resolved $resolved exceeds the two-container cap", resolved.size <= 2)
            assertEquals(
                "only the most severe tone may keep its semantic color",
                semanticToneBudget(tones),
                resolved,
            )
        }
    }

    @Test
    fun duplicateScreenNeverNeutralizesErrorTone() {
        duplicateStates().forEach { uiState ->
            val tones = duplicateScreenTones(uiState)
            assertEquals(RavenStatusTone.ERROR, resolveStatusTone(RavenStatusTone.ERROR, tones))
        }
        assertEquals(RavenStatusTone.ERROR, resolveStatusTone(RavenStatusTone.ERROR, emptySet()))
    }

    @Test
    fun duplicateScreenWithoutErrorKeepsWarningAndNeutralizesSuccess() {
        val uiState = duplicateState(groups = listOf(group(downloadCopy("a"), localCopy("b"))))
        val tones = duplicateScreenTones(uiState)
        assertTrue(tones.contains(RavenStatusTone.WARNING))
        assertTrue(tones.contains(RavenStatusTone.SUCCESS))

        assertEquals(RavenStatusTone.WARNING, resolveStatusTone(RavenStatusTone.WARNING, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.SUCCESS, tones))
    }

    @Test
    fun duplicateScreenWithErrorNeutralizesWarningAndSuccess() {
        val uiState = duplicateState(
            errorMessage = "扫描失败",
            groups = listOf(group(downloadCopy("a"), localCopy("b"))),
        )
        val tones = duplicateScreenTones(uiState)
        assertTrue(tones.contains(RavenStatusTone.ERROR))

        assertEquals(RavenStatusTone.ERROR, resolveStatusTone(RavenStatusTone.ERROR, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.WARNING, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.SUCCESS, tones))
    }

    @Test
    fun duplicateScreenDerivesSuccessOnlyForDownloadedCopies() {
        val localOnly = duplicateState(groups = listOf(group(localCopy("a"), localCopy("b"))))
        assertFalse(duplicateScreenTones(localOnly).contains(RavenStatusTone.SUCCESS))

        val mixed = duplicateState(groups = listOf(group(localCopy("a"), downloadCopy("b"))))
        assertTrue(duplicateScreenTones(mixed).contains(RavenStatusTone.SUCCESS))
    }

    @Test
    fun duplicateScreenWithoutGroupsKeepsSummarySuccessTone() {
        val uiState = duplicateState()
        val tones = duplicateScreenTones(uiState)
        assertTrue(tones.contains(RavenStatusTone.SUCCESS))
        assertEquals(RavenStatusTone.SUCCESS, resolveStatusTone(RavenStatusTone.SUCCESS, tones))
    }

    @Test
    fun duplicateScreenWithErrorNeutralizesEmptyGroupSummarySuccess() {
        val uiState = duplicateState(errorMessage = "扫描失败")
        val tones = duplicateScreenTones(uiState)
        assertTrue(tones.contains(RavenStatusTone.ERROR))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.SUCCESS, tones))
    }

    @Test
    fun duplicateScreenPendingDeleteOfLastCopyIntroducesErrorTone() {
        val uiState = duplicateState(
            groups = listOf(group(downloadCopy("a"), downloadCopy("b"))),
            pendingDeleteCopy = downloadCopy("a"),
            pendingDeleteIsLastCopy = true,
        )
        val tones = duplicateScreenTones(uiState)
        assertTrue(tones.contains(RavenStatusTone.ERROR))

        assertEquals(RavenStatusTone.ERROR, resolveStatusTone(RavenStatusTone.ERROR, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.WARNING, tones))
    }

    @Test
    fun duplicateScreenFilesRouteTonesThroughSharedBudget() {
        listOf(
            "DuplicateScanSummary.kt",
            "DuplicateScannerScreen.kt",
            "DuplicateGroupCard.kt",
            "DuplicateCopyRow.kt",
        ).forEach { file ->
            val source = settingsSource(file)
            assertTrue("$file must resolve tones through resolveStatusTone", source.contains("resolveStatusTone("))
            assertTrue("$file must keep the status shape channel", source.contains("statusIconFor("))
        }
    }

    @Test
    fun storageTransferProgressByteCountIsNotClipped() {
        val call = textCallRendering(settingsSource("StorageTransferProgress.kt"), "progress.doneBytes")
        assertFalse("byte count must not be capped to a single line", call.contains("maxLines = 1"))
        assertFalse("byte count must not be ellipsized", call.contains("TextOverflow.Ellipsis"))
        assertFalse("byte count must not be clipped", call.contains("TextOverflow.Clip"))
    }

    private fun duplicateStates(): List<DuplicateScannerUiState> = listOf(
        duplicateState(),
        duplicateState(groups = listOf(group(downloadCopy("a"), downloadCopy("b")))),
        duplicateState(groups = listOf(group(localCopy("a"), localCopy("b")))),
        duplicateState(errorMessage = "扫描失败", groups = listOf(group(downloadCopy("a"), localCopy("b")))),
        duplicateState(
            groups = listOf(group(downloadCopy("a"), downloadCopy("b"))),
            pendingDeleteCopy = downloadCopy("a"),
            pendingDeleteIsLastCopy = true,
        ),
        duplicateState(
            groups = listOf(group(downloadCopy("a"), downloadCopy("b"))),
            pendingDeleteCopy = downloadCopy("a"),
            pendingDeleteIsLastCopy = false,
        ),
    )

    private fun duplicateState(
        errorMessage: String? = null,
        groups: List<DuplicateGroup> = emptyList(),
        pendingDeleteCopy: DuplicateCopy? = null,
        pendingDeleteIsLastCopy: Boolean = false,
    ): DuplicateScannerUiState = DuplicateScannerUiState(
        report = DuplicateScanReport(groups = groups, scannedBooks = 12, hashedCandidates = 6),
        errorMessage = errorMessage,
        pendingDeleteCopy = pendingDeleteCopy,
        pendingDeleteIsLastCopy = pendingDeleteIsLastCopy,
    )

    private fun group(vararg copies: DuplicateCopy): DuplicateGroup =
        DuplicateGroup(fingerprint = "fingerprint-${copies.size}", copies = copies.toList())

    private fun downloadCopy(id: String): DuplicateCopy = copy(id, DuplicateSource.DOWNLOAD)

    private fun localCopy(id: String): DuplicateCopy = copy(id, DuplicateSource.LOCAL)

    private fun copy(id: String, source: DuplicateSource): DuplicateCopy = DuplicateCopy(
        source = source,
        id = id,
        siteId = SiteId("site-$id"),
        mediaId = "media-$id",
        title = "标题 $id",
        pageCount = 120,
        sizeBytes = 12_345_678L,
    )

    private fun settingsSource(relativePath: String): String =
        File(resolveRepoRoot(), "feature/settings/src/main/kotlin/com/raven/app/feature/settings/$relativePath")
            .readText()

    private fun resolveRepoRoot(): File {
        var current: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "feature/settings").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Unable to resolve Raven repository root from ${System.getProperty("user.dir")}")
    }

    /** Extracts the `Text(...)` call that renders [needle] so overflow rules can be asserted. */
    private fun textCallRendering(source: String, needle: String): String {
        val needleIndex = source.indexOf(needle)
        assertTrue("needle $needle not found", needleIndex >= 0)
        val callStart = source.lastIndexOf("Text(", needleIndex)
        assertTrue("no Text( call found before $needle", callStart >= 0)
        var depth = 0
        var index = callStart + "Text".length
        while (index < source.length) {
            when (source[index]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return source.substring(callStart, index + 1)
                }
            }
            index++
        }
        error("unterminated Text( call for $needle")
    }

    private fun RavenStatusTone.isSemantic(): Boolean =
        this == RavenStatusTone.SUCCESS || this == RavenStatusTone.WARNING || this == RavenStatusTone.ERROR
}
