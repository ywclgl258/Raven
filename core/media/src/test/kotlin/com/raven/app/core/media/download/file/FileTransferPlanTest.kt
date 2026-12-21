package com.raven.app.core.media.download.file

import com.raven.app.core.common.RustParsers
import org.junit.Assert.assertEquals
import org.junit.Test

class FileTransferPlanTest {
    @Test
    fun manifestMergesInOriginalOrderAndCountsOnlyIncomingBytes() {
        val previous = listOf(OfflineFileUnit("c1", "one"), OfflineFileUnit("c2", "two"))
        val units = listOf(FileUnit("c1", "new", expectedBytes = 20), FileUnit("c3", "three", expectedBytes = 5))
        for (old in listOf(previous, emptyList())) {
            for (incoming in listOf(units, units + FileUnit("c3", "big", expectedBytes = Long.MAX_VALUE))) {
                val expected = FileManifestPlan.local(old, incoming)
                assertEquals(if (RustParsers.available) expected else null, FileManifestPlan.native(old, incoming))
            }
        }
        assertEquals(FileManifestPlan(listOf(2, 1, 3), 25L), FileManifestPlan.resolve(previous, units))
    }

    @Test
    fun inspectionStopsAtFirstGapAndVerifiesActualBytesAfterFetch() {
        val valid = FileProbe(5, null)
        val gap = FileProbe(3, 5)
        val sample = FileInspection(6, 3, 12L, false, listOf(valid, gap, valid))
        fun check(input: FileInspection): FileCheckpoint {
            val expected = input.local()
            assertEquals(if (RustParsers.available) expected else null, input.native())
            return expected
        }
        assertEquals(FileCheckpoint(FileAction.ADVANCE, 4, 17L, 4f / 6f), check(sample))
        val missing = sample.copy(probes = listOf(gap, valid))
        assertEquals(FileAction.FETCH, check(missing).action)
        assertEquals(FileAction.FAILED, check(missing.copy(fetched = true)).action)
        assertEquals(FileAction.FAILED, check(missing.copy(fetched = true, probes = listOf(FileProbe(0, null)))).action)
        val full = sample.copy(fetched = true, probes = listOf(valid, valid, valid))
        assertEquals(FileCheckpoint(FileAction.COMPLETE, 6, 27L, 1f), check(full))
        assertEquals(Long.MAX_VALUE, check(full.copy(bytes = Long.MAX_VALUE)).bytes)
    }
}
