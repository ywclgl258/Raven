package com.raven.app.feature.settings

import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.media.storage.StorageStatus
import com.raven.app.core.model.StorageLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Locks the DESIGN_SYSTEM v3.2 restraint rules for the settings feature:
 * §8.2 concurrent semantic containers per screen stay inside the budget (error states keep
 * their semantic color), and §3 file paths / counts are never truncated with Ellipsis.
 */
class RavenSettingsRestraintTest {
    @Test
    fun semanticToneBudgetNeverExceedsTwoConcurrentSemanticContainers() {
        val combinations = listOf(
            emptySet(),
            setOf(RavenStatusTone.SUCCESS),
            setOf(RavenStatusTone.WARNING),
            setOf(RavenStatusTone.ERROR),
            setOf(RavenStatusTone.SUCCESS, RavenStatusTone.WARNING),
            setOf(RavenStatusTone.SUCCESS, RavenStatusTone.ERROR),
            setOf(RavenStatusTone.WARNING, RavenStatusTone.ERROR),
            setOf(RavenStatusTone.SUCCESS, RavenStatusTone.WARNING, RavenStatusTone.ERROR),
        )
        combinations.forEach { tones ->
            val budget = semanticToneBudget(tones)
            assertTrue("budget $budget exceeds the two-container cap", budget.size <= 2)
            val resolved = tones.map { resolveStatusTone(it, tones) }.filter { it.isSemantic() }.toSet()
            assertTrue("resolved $resolved exceeds the two-container cap", resolved.size <= 2)
        }
    }

    @Test
    fun errorToneIsNeverNeutralized() {
        val tones = setOf(RavenStatusTone.SUCCESS, RavenStatusTone.WARNING, RavenStatusTone.ERROR)
        assertEquals(RavenStatusTone.ERROR, resolveStatusTone(RavenStatusTone.ERROR, tones))
        assertEquals(RavenStatusTone.ERROR, resolveStatusTone(RavenStatusTone.ERROR, emptySet()))
    }

    @Test
    fun webDavScreenKeepsErrorAloneAndNeutralizesSuccessAndWarning() {
        val uiState = BackupRestoreUiState(
            webDavError = "上传失败",
            webDavWarnings = listOf("远端时间戳写入失败"),
            webDavStatusMessage = "同步完成",
        )
        val tones = webDavScreenTones(uiState)
        assertTrue(tones.contains(RavenStatusTone.ERROR))
        assertTrue(tones.contains(RavenStatusTone.WARNING))
        assertTrue(tones.contains(RavenStatusTone.SUCCESS))

        assertEquals(RavenStatusTone.ERROR, resolveStatusTone(RavenStatusTone.ERROR, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.WARNING, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.SUCCESS, tones))
    }

    @Test
    fun webDavScreenKeepsWarningWhenNoErrorIsPresent() {
        val uiState = BackupRestoreUiState(
            webDavWarnings = listOf("远端时间戳写入失败"),
            webDavStatusMessage = "同步完成",
        )
        val tones = webDavScreenTones(uiState)
        assertEquals(RavenStatusTone.WARNING, resolveStatusTone(RavenStatusTone.WARNING, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.SUCCESS, tones))
    }

    @Test
    fun storageScreenNeutralizesSuccessAndWarningWhenErrorIsPresent() {
        val uiState = StorageMigrationUiState(
            sharedSupported = true,
            status = storageStatus(sharedWritable = false),
            errorMessage = "迁移未完成",
        )
        val tones = storageScreenTones(uiState)
        assertTrue(tones.contains(RavenStatusTone.ERROR))

        assertEquals(RavenStatusTone.ERROR, resolveStatusTone(RavenStatusTone.ERROR, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.WARNING, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.SUCCESS, tones))
    }

    @Test
    fun storageScreenKeepsWarningAndNeutralizesSuccessWhenPendingSwitchExists() {
        val uiState = StorageMigrationUiState(
            sharedSupported = true,
            status = storageStatus(sharedWritable = true, pendingLocation = StorageLocation.SHARED),
        )
        val tones = storageScreenTones(uiState)
        assertTrue(tones.contains(RavenStatusTone.WARNING))
        assertEquals(RavenStatusTone.WARNING, resolveStatusTone(RavenStatusTone.WARNING, tones))
        assertEquals(RavenStatusTone.NEUTRAL, resolveStatusTone(RavenStatusTone.SUCCESS, tones))
    }

    @Test
    fun storageScreenReportsUnwritableSharedDirectoryAsErrorTone() {
        val uiState = StorageMigrationUiState(
            sharedSupported = true,
            status = storageStatus(sharedWritable = false),
        )
        assertTrue(storageScreenTones(uiState).contains(RavenStatusTone.ERROR))
    }

    @Test
    fun duplicateCopyRowDoesNotEllipsizeFilePath() {
        val source = settingsSource("DuplicateCopyRow.kt")
        val pathCall = textCallRendering(source, "copy.sourceRoot")
        assertFalse(
            "file path must wrap instead of being ellipsized",
            pathCall.contains("TextOverflow.Ellipsis"),
        )
        assertFalse("file path must not be capped to a single line", pathCall.contains("maxLines = 1"))
    }

    @Test
    fun duplicateCopyRowKeepsTitleEllipsisForLongTitles() {
        val source = settingsSource("DuplicateCopyRow.kt")
        val titleCall = textCallRendering(source, "copy.title")
        assertTrue(
            "plain titles keep their two-line ellipsis budget",
            titleCall.contains("TextOverflow.Ellipsis"),
        )
    }

    @Test
    fun settingsModuleDoesNotEllipsizePathsOrCounts() {
        val guarded = listOf(
            "StorageTransferProgress.kt" to "progress.currentFileName",
            "StorageLocationSummary.kt" to "status?.activePath",
            "WebDavPreview.kt" to "davPreview.remoteFileName",
        )
        guarded.forEach { (file, needle) ->
            val call = textCallRendering(settingsSource(file), needle)
            assertFalse(
                "$file must not ellipsize $needle",
                call.contains("TextOverflow.Ellipsis"),
            )
        }
    }

    private fun storageStatus(
        sharedWritable: Boolean,
        pendingLocation: StorageLocation? = null,
    ): StorageStatus = StorageStatus(
        activeLocation = StorageLocation.PRIVATE,
        configuredLocation = StorageLocation.PRIVATE,
        pendingLocation = pendingLocation,
        sharedPermissionGranted = true,
        sharedWritable = sharedWritable,
        activePath = "/data/user/0/com.raven.app/files",
        sharedPath = "/storage/emulated/0/Raven",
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
        val ranges = textCallRanges(source)
        var searchFrom = 0
        while (true) {
            val needleIndex = source.indexOf(needle, searchFrom)
            assertTrue("needle $needle not found", needleIndex >= 0)
            val range = ranges.firstOrNull { needleIndex in it }
            if (range != null) return source.substring(range.first, range.last + 1)
            searchFrom = needleIndex + needle.length
        }
    }

    /**
     * Locates every top-level `Text(...)` call by balanced parentheses, skipping string
     * literals so parentheses inside copy cannot shift the matching.
     */
    private fun textCallRanges(source: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var index = 0
        while (true) {
            val start = source.indexOf("Text(", index)
            if (start < 0) break
            index = start + "Text(".length
            val previous = if (start > 0) source[start - 1] else ' '
            if (previous.isLetterOrDigit() || previous == '.') continue
            val close = matchingParen(source, start + "Text(".length - 1)
            if (close > 0) ranges += start..close
        }
        return ranges
    }

    /** Index of the parenthesis matching the one at [openIndex], ignoring string literals. */
    private fun matchingParen(source: String, openIndex: Int): Int {
        var depth = 0
        var index = openIndex
        var inString = false
        while (index < source.length) {
            val char = source[index]
            when {
                inString && char == '\\' -> index++
                char == '"' -> inString = !inString
                inString -> Unit
                char == '(' -> depth++
                char == ')' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
            index++
        }
        return -1
    }

    private fun RavenStatusTone.isSemantic(): Boolean =
        this == RavenStatusTone.SUCCESS || this == RavenStatusTone.WARNING || this == RavenStatusTone.ERROR
}
