package com.raven.app.sites.gallery

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PixiBB 模特目录：缺少后续页属于正常的列表末尾，但必须留下可观察的 WARN；
 * 首页缺失则是真实错误，不能被回退掩盖。
 */
class PixiBBDirectoryFallbackTest {

    @Test
    fun missingLaterDirectoryPageEndsPagingAndLogsWarning() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = PixiBBSitePlugin(http)
        val directory = requireNotNull(plugin.directorySource)
        val (entries, warnings) = captureWarnings {
            directory.loadDirectory(section = "models", page = 2)
        }

        assertTrue(entries.isEmpty())
        assertTrue(
            warnings.any { it.tag == "PixiBB" && it.message.contains("第 2 页不存在") },
        )
        val firstPageError = runCatching { directory.loadDirectory(section = "models", page = 1) }.exceptionOrNull()
        assertTrue(firstPageError is SiteException.NotFound)
    }

    @Test
    fun emptyModelSearchReturnsNoEntriesAndLogsWarning() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = PixiBBSitePlugin(http)
        val directory = requireNotNull(plugin.directorySource)
        val (entries, warnings) = captureWarnings {
            directory.loadDirectory(section = "models", page = 1, query = "no-such-model")
        }

        assertTrue(entries.isEmpty())
        assertTrue(
            warnings.any { it.tag == "PixiBB" && it.message.contains("模特搜索无结果") },
        )
    }

    private suspend fun <T> captureWarnings(block: suspend () -> T): Pair<T, List<RavenLog.Entry>> {
        val warnings = mutableListOf<RavenLog.Entry>()
        val sink = RavenLog.Sink { entry -> if (entry.level == RavenLog.Level.WARN) warnings += entry }
        RavenLog.addSink(sink)
        return try {
            block() to warnings.toList()
        } finally {
            RavenLog.removeSink(sink)
        }
    }
}