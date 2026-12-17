package com.raven.app.sites.comic

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.GalleryDetail
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 受限章节的预览图回退必须保持目录可用，并且在诊断日志里留下可观察的痕迹，
 * 而不是静默吞掉异常返回空结果。
 */
class CopyHotRestrictedPreviewTest {

    @Test
    fun lockedChapterListEntryKeepsDirectoryAndReportsSkippedPreview() = runTest {
        val http = FakeHttpClientAdapter()
        stubRelaApi(
            http = http,
            pathWord = "locked-by-list",
            chaptersJson = """{"code":200,"results":{"total":1,"list":[
                {"uuid":"lock-1","name":"第1话","ordered":1,"is_lock":true}
            ]}}""",
        )

        val (detail, warnings) = loadCapturingWarnings(http, "locked-by-list")

        assertRestrictedPreviewFallback(detail = detail, chapterUuid = "lock-1")
        // 列表已标记受限时不再请求章节图片接口。
        assertTrue(http.recordedRequests.none { it.url.contains("/chapter/") })
        assertWarnedSkippedPreview(warnings)
    }

    @Test
    fun chapterPayloadLockKeepsDirectoryAndReportsSkippedPreview() = runTest {
        val http = FakeHttpClientAdapter()
        stubRelaApi(
            http = http,
            pathWord = "locked-by-payload",
            chaptersJson = """{"code":200,"results":{"total":1,"list":[
                {"uuid":"ch-9","name":"第1话","ordered":1}
            ]}}""",
        )
        http.onMatch({ it.url.contains("/api/v3/comic/locked-by-payload/chapter/ch-9") }) {
            FakeHttpClientAdapter.htmlResponse(
                it.url,
                """{"code":200,"results":{"chapter":{"uuid":"ch-9","is_lock":true,
                   "contents":[{"url":"https://img.example/preview.webp"}]}}}""",
            )
        }

        val (detail, warnings) = loadCapturingWarnings(http, "locked-by-payload")

        assertRestrictedPreviewFallback(detail = detail, chapterUuid = "ch-9")
        assertTrue(http.recordedRequests.any { it.url.contains("/chapter/ch-9") })
        assertWarnedSkippedPreview(warnings)
    }

    private suspend fun loadCapturingWarnings(
        http: FakeHttpClientAdapter,
        pathWord: String,
    ): Pair<GalleryDetail, List<RavenLog.Entry>> {
        val warnings = mutableListOf<RavenLog.Entry>()
        val sink = RavenLog.Sink { entry -> if (entry.level == RavenLog.Level.WARN) warnings += entry }
        RavenLog.addSink(sink)
        return try {
            val detail = RelamanhuaSitePlugin(http)
                .gallerySource.loadGalleryDetail("https://www.relamanhua.com/comic/$pathWord")
            detail to warnings.toList()
        } finally {
            RavenLog.removeSink(sink)
        }
    }

    private fun stubRelaApi(http: FakeHttpClientAdapter, pathWord: String, chaptersJson: String) {
        http.onMatch({ it.url.contains("/api/v3/comic2/$pathWord") }) {
            FakeHttpClientAdapter.htmlResponse(
                it.url,
                """{"code":200,"results":{
                   "comic":{"uuid":"uuid-$pathWord","name":"Restricted Demo","path_word":"$pathWord",
                            "cover":"https://img.example/cover.jpg","popular":12,
                            "brief":"Restricted preview","datetime_updated":"2026-05-01",
                            "region":{"display":"日漫"},"status":{"display":"连载中"},
                            "author":[{"name":"Auth","path_word":"auth"}],
                            "theme":[{"name":"校园","path_word":"xiaoyuan"}]},
                   "groups":{"default":{"path_word":"default","name":"默认"}}}}""",
            )
        }
        http.onMatch({ it.url.contains("/api/v3/comic/$pathWord/group/") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, chaptersJson)
        }
        http.onMatch({ it.url.contains("/api/v3/comments") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, """{"code":200,"results":{"list":[]}}""")
        }
    }

    private fun assertRestrictedPreviewFallback(detail: GalleryDetail, chapterUuid: String) {
        assertTrue(detail.pages.isEmpty())
        assertEquals(0, detail.pageCount)
        assertEquals(0, detail.item.pageCount)
        assertEquals("本章受限", detail.item.extra["accessLabel"])
        assertEquals("true", detail.item.extra["chapterRestricted"])
        assertEquals(chapterUuid, detail.item.extra["chapterUuid"])
    }

    private fun assertWarnedSkippedPreview(warnings: List<RavenLog.Entry>) {
        assertTrue(
            warnings.any { it.tag == "Gallery" && it.message.contains("保留章节目录并跳过预览图") },
        )
    }
}