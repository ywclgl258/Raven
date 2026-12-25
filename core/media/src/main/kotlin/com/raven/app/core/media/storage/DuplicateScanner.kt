package com.raven.app.core.media.storage

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class DuplicateSource {
    DOWNLOAD,
    LOCAL,
}

/**
 * Input candidate representing one complete comic/gallery book whose [pageFiles] are already
 * ordered in natural reader page order.
 */
data class DuplicateBookCandidate(
    val source: DuplicateSource,
    val id: String,
    val siteId: SiteId,
    val mediaId: String,
    val title: String,
    val pageFiles: List<File>,
    val validatePage: (File) -> Boolean = { it.isFile && it.length() > 0L },
    val sourceRoot: String = "",
)

/**
 * Verified duplicate copy entry surfaced to the user for explicit per-copy removal.
 */
data class DuplicateCopy(
    val source: DuplicateSource,
    val id: String,
    val siteId: SiteId,
    val mediaId: String,
    val title: String,
    val pageCount: Int,
    val sizeBytes: Long,
    val sourceRoot: String = "",
) {
    val identityKey: Triple<DuplicateSource, String, String> get() = Triple(source, id, sourceRoot)
}

/**
 * Group of books sharing an identical page-by-page SHA-256 content fingerprint.
 */
data class DuplicateGroup(
    val fingerprint: String,
    val copies: List<DuplicateCopy>,
) {
    val unitBytes: Long get() = copies.firstOrNull()?.sizeBytes ?: 0L
    val reclaimableBytes: Long get() = if (copies.size > 1) unitBytes * (copies.size - 1) else 0L
}

/**
 * Aggregate scan report across downloaded books and local imported books.
 */
data class DuplicateScanReport(
    val groups: List<DuplicateGroup>,
    val scannedBooks: Int,
    val hashedCandidates: Int,
) {
    val totalReclaimableBytes: Long get() = groups.sumOf { it.reclaimableBytes }
}

/**
 * Whole-book duplicate detector (F41).
 *
 * 1. Pre-filters all complete downloaded & local books by `(pageCount, totalBytes)`.
 * 2. Computes page-by-page natural-order SHA-256 concatenated into an overall book SHA-256 digest
 *    only for colliding buckets (`size >= 2`), verifying file length and modification time stability.
 * 3. Never deletes any files directly — callers present the report for user confirmation and route
 *    deletions through `DownloadCoordinator` / `LocalLibraryImporter`.
 */
class DuplicateScanner(
    private val localImporter: LocalLibraryImporter? = null,
    private val downloadedBookProvider: ((shouldStop: () -> Boolean) -> List<DuplicateBookCandidate>)? = null,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
) {
    private data class MeasuredBook(
        val candidate: DuplicateBookCandidate,
        val pageLengths: List<Long>,
    ) {
        val totalBytes: Long = pageLengths.sum()
        val pageCount: Int = pageLengths.size

        fun toCopy(): DuplicateCopy = DuplicateCopy(
            source = candidate.source,
            id = candidate.id,
            siteId = candidate.siteId,
            mediaId = candidate.mediaId,
            title = candidate.title,
            pageCount = pageCount,
            sizeBytes = totalBytes,
            sourceRoot = candidate.sourceRoot,
        )
    }

    suspend fun scanAll(
        isVisible: (DuplicateBookCandidate) -> Boolean = { true },
    ): DuplicateScanReport = withContext(dispatchers.io) {
        val coroutineCtx = currentCoroutineContext()
        val shouldStop: () -> Boolean = {
            runCatching { coroutineCtx.ensureActive(); false }.getOrDefault(true)
        }
        val books = buildList {
            downloadedBookProvider?.invoke(shouldStop)?.let(::addAll)
            localImporter?.duplicateBookCandidates(shouldStop)?.let(::addAll)
        }
        scanCandidates(books.filter(isVisible), shouldStop)
    }

    fun scanCandidates(
        books: List<DuplicateBookCandidate>,
        shouldStop: () -> Boolean = { false },
    ): DuplicateScanReport {
        val measured = books.mapNotNull { candidate ->
            if (shouldStop()) return DuplicateScanReport(emptyList(), 0, 0)
            val lengths = candidate.pageFiles.map { file ->
                if (shouldStop()) return DuplicateScanReport(emptyList(), 0, 0)
                if (file.isFile) file.length() else 0L
            }
            if (lengths.isEmpty() || lengths.any { it <= 0L }) null else MeasuredBook(candidate, lengths)
        }
        if (measured.isEmpty()) return DuplicateScanReport(emptyList(), 0, 0)

        var hashedCount = 0
        val valid = BooleanArray(measured.size) { true }
        for (bucket in measured.withIndex().groupBy { it.value.pageCount to it.value.totalBytes }.values) {
            if (bucket.size < 2) continue
            for (entry in bucket) {
                if (shouldStop()) return DuplicateScanReport(emptyList(), measured.size, hashedCount)
                hashedCount += 1
                valid[entry.index] = entry.value.validPages(shouldStop)
                if (shouldStop()) return DuplicateScanReport(emptyList(), measured.size, hashedCount)
            }
        }
        if (shouldStop()) return DuplicateScanReport(emptyList(), measured.size, hashedCount)

        val result = checkNotNull(RustParsers.largeRequest(740, {
            int(measured.size)
            measured.forEachIndexed { index, entry ->
                int(index)
                flag(false)
                int(entry.candidate.pageFiles.size)
                entry.candidate.pageFiles.forEach { file -> text(file.absolutePath) }
            }
        }) {
            val scannedBooks = int()
            val hashedCandidates = int()
            val groupCount = count(8)
            val groups = List(groupCount) {
                val fingerprint = text()
                val memberCount = count(Int.SIZE_BYTES)
                val members = IntArray(memberCount) { int() }
                fingerprint to members
            }
            Triple(scannedBooks, hashedCandidates, groups)
        }) { "Rust op 740 unavailable" }

        val (scannedBooks, hashedCandidates, rustGroups) = result
        if (shouldStop()) return DuplicateScanReport(emptyList(), scannedBooks, hashedCandidates)

        val groups = rustGroups.mapNotNull { (fingerprint, memberIds) ->
            val copies = memberIds
                .asSequence()
                .filter { it in measured.indices && valid[it] }
                .map { measured[it].toCopy() }
                .sortedWith(
                    compareBy<DuplicateCopy> { it.siteId.value }.thenBy { it.title }.thenBy { it.id },
                )
                .toList()
            if (copies.size > 1) DuplicateGroup(fingerprint = fingerprint, copies = copies) else null
        }.sortedByDescending { it.reclaimableBytes }

        return DuplicateScanReport(
            groups = groups,
            scannedBooks = scannedBooks,
            hashedCandidates = hashedCandidates,
        )
    }

    private fun MeasuredBook.validPages(shouldStop: () -> Boolean): Boolean {
        for ((index, file) in candidate.pageFiles.withIndex()) {
            if (shouldStop()) return false
            if (!file.isFile || file.length() != pageLengths[index]) return false
            val valid = try {
                candidate.validatePage(file)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: IOException) {
                RavenLog.d("DuplicateScanner", "Skipped unreadable page during duplicate scan")
                return false
            } catch (_: SecurityException) {
                RavenLog.d("DuplicateScanner", "Skipped inaccessible page during duplicate scan")
                return false
            }
            if (!valid) return false
        }
        return true
    }
}
