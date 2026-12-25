package com.raven.app

import com.raven.app.feature.settings.ApkSignatureVerifier
import com.raven.app.feature.settings.StartupUpdateController
import com.raven.app.feature.settings.UpdateVerificationException
import com.raven.app.feature.settings.RavenAppInfo
import com.raven.app.feature.settings.RavenUpdater
import com.raven.app.feature.settings.UpdateCheckOutcome
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import com.raven.app.core.network.RavenHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StartupUpdateCheckTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun groupsEveryMissedReleaseWithoutDownloadingBeforeConsent() = runTest {
        MockWebServer().use { server ->
            server.enqueue(latest())
            server.enqueue(MockResponse().setBody("""[
                {"tag_name":"v1.1.13","body":"未来版本"},
                {"tag_name":"v1.1.12"},
                {"tag_name":"v1.1.11","draft":true},
                {"tag_name":"v1.1.10","name":null,"body":"- 提升搜索速度\n- 修复闪退"},
                {"tag_name":"v1.1.9","prerelease":true},
                {"tag_name":"v1.1.11-rc.1"},
                {"tag_name":"v1.1.8","name":"优化下载"},
                {"tag_name":"V1.1.10"},
                {"tag_name":"v1.1.7","body":"已安装"},
                {"tag_name":"v1.1.6"},
                {"tag_name":"not-a-version"}
            ]"""))
            val controller = controller(server)
            assertTrue(controller.check(true) is UpdateCheckOutcome.UpdateAvailable)
            val state = controller.state.filterNotNull().first { !it.loadingHistory }
            assertTrue(state.history.complete)
            val versions = state.history.versions
            assertEquals(listOf("v1.1.12", "v1.1.10", "v1.1.8"), versions.map { it.tag })
            assertEquals(listOf("新增跳章", "优化目录"), versions.first().points)
            assertEquals(listOf("提升搜索速度", "修复闪退"), versions[1].points)
            assertEquals(listOf("优化下载"), versions.last().points)
            assertNull(controller.takePendingInstall())
            controller.dismiss()
            assertNull(controller.state.value)
            assertEquals(UpdateCheckOutcome.Throttled, controller.check(true))
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun paginationIncludesSkippedVersionsDownToInstalledBoundary() = runTest {
        MockWebServer().use { server ->
            server.enqueue(latest(tag = "v1.1.30"))
            val page = (30 downTo 11).joinToString(",") { """{"tag_name":"v1.1.$it"}""" }
            server.enqueue(MockResponse().setBody("[$page]"))
            server.enqueue(MockResponse().setBody("""[{"tag_name":"v1.1.8"},{"tag_name":"v1.1.7"}]"""))
            val controller = controller(server)
            controller.check(true)
            val versions = controller.state.filterNotNull().first { !it.loadingHistory }.history.versions
            assertEquals(21, versions.size)
            assertEquals("v1.1.8", versions.last().tag)
            assertEquals("/releases/latest", server.takeRequest().path)
            assertEquals("/releases?per_page=20&page=1", server.takeRequest().path)
            assertEquals("/releases?per_page=20&page=2", server.takeRequest().path)
        }
    }

    @Test
    fun retriesHistoryAndOnlyHandsOffVerifiedDownloadOnce() = runTest {
        MockWebServer().use { server ->
            server.enqueue(latest())
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("""[{"tag_name":"v1.1.9","body":"调整布局"}]"""))
            server.enqueue(MockResponse().setBody("bad"))
            server.enqueue(MockResponse().setBody("apk"))
            val controller = controller(server)
            controller.check(true)
            val states = controller.state.filterNotNull()
            val partial = states.first { !it.loadingHistory }
            assertFalse(partial.history.complete)
            assertEquals("v1.1.12", partial.history.versions.single().tag)
            controller.loadHistory()
            assertEquals(2, states.first { it.history.complete }.history.versions.size)

            controller.downloadAndInstall()
            controller.downloadAndInstall()
            assertEquals("签名无效", states.first { it.update.downloadError != null }.update.downloadError)
            assertNull(controller.takePendingInstall())
            controller.downloadAndInstall()
            val ready = states.first { it.update.readyApk != null }.update
            assertEquals("apk", ready.readyApk?.readText())
            assertEquals(ready.readyApk, controller.takePendingInstall())
            assertNull(controller.takePendingInstall())
            assertNull(controller.state.value)
            assertEquals(5, server.requestCount)
        }
    }

    @Test
    fun mirrorHistoryCoversInstalledVersionAndCachedApkStillRequiresTap() = runTest {
        MockWebServer().use { server ->
            val history = """[{"tag_name":"v1.1.8","body":"优化启动"},{"tag_name":"v1.1.7"}]"""
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(latest(history = history))
            server.enqueue(MockResponse().setBody("apk"))
            server.enqueue(latest(history = history))
            val dir = tempFolder.newFolder()
            val first = controller(server, dir, mirror = server.url("/mirror").toString())
            first.check(true)
            val state = first.state.filterNotNull().first { !it.loadingHistory }
            assertEquals(listOf("v1.1.12", "v1.1.8"), state.history.versions.map { it.tag })
            assertEquals(2, server.requestCount)
            first.downloadAndInstall()
            first.state.filterNotNull().first { it.update.readyApk != null }
            val file = first.takePendingInstall()
            val next = controller(server, dir, now = 1_000L + RavenUpdater.AUTO_CHECK_INTERVAL_MS)
            next.check(true)
            assertEquals(file, next.state.value?.update?.release?.cachedApk)
            assertNull(next.takePendingInstall())
            next.downloadAndInstall()
            next.state.filterNotNull().first { it.update.readyApk != null }
            assertEquals(file, next.takePendingInstall())
            assertEquals(4, server.requestCount)
        }
    }

    @Test
    fun primaryHistoryFailureFallsBackToMatchingMirrorNotesWithoutChangingSelectedAsset() = runTest {
        MockWebServer().use { server ->
            server.enqueue(latest())
            server.enqueue(MockResponse().setBody("invalid metadata"))
            server.enqueue(latest(history = """[
                {"tag_name":"v1.1.11","body":"## 新增功能\n新增书签；优化分页。修复同步失败"},
                {"tag_name":"v1.1.7"}
            ]"""))
            val controller = controller(server, mirror = server.url("/mirror").toString())
            controller.check(true)
            val state = controller.state.filterNotNull().first { !it.loadingHistory }
            assertTrue(state.history.complete)
            assertEquals(listOf("新增书签", "优化分页。", "修复同步失败"), state.history.versions.last().points)
            assertEquals(server.url("/releases").toString(), state.update.release.sourceBaseUrl)
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun cancelledDownloadCannotReopenPromptOrStartInstallation() = runTest {
        MockWebServer().use { server ->
            server.enqueue(latest(history = """[{"tag_name":"v1.1.7"}]"""))
            server.enqueue(MockResponse().setBody("apk"))
            val controller = controller(server)
            controller.check(true)
            controller.downloadAndInstall()
            assertTrue(controller.state.value?.update?.isDownloading == true)
            controller.dismiss()
            assertNull(controller.state.value)
            assertNull(controller.takePendingInstall())
        }
    }

    @Test
    fun installedOrOlderReleaseDoesNotOpenPromptOrLoadHistory() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(latest(tag = "v1.1.7"))
            server.enqueue(latest(tag = "v1.1.6"))
            val dir = tempFolder.newFolder()
            val first = controller(server, dir)
            repeat(2) {
                val failure = first.check(true) as UpdateCheckOutcome.Error
                assertTrue(failure.message, failure.message.contains("503"))
                assertNull(first.state.value)
                first.downloadAndInstall()
                assertNull(first.takePendingInstall())
            }
            val recovered = controller(server, dir)
            assertEquals(UpdateCheckOutcome.UpToDate("1.1.7", "v1.1.7"), recovered.check(true))
            assertNull(recovered.state.value)
            assertEquals(UpdateCheckOutcome.Throttled, recovered.check(true))
            assertEquals(UpdateCheckOutcome.Throttled, controller(server, dir).check(true))
            assertEquals(3, server.requestCount)

            val next = controller(server, dir, now = 1_000L + RavenUpdater.AUTO_CHECK_INTERVAL_MS)
            assertEquals(UpdateCheckOutcome.UpToDate("1.1.7", "v1.1.6"), next.check(true))
            assertNull(next.state.value)
            assertNull(next.takePendingInstall())
            assertEquals(4, server.requestCount)
            repeat(4) { assertEquals("/releases/latest", server.takeRequest().path) }
        }
    }

    @Test
    fun disabledSettingAndDebugNeverHitTheUpdateEndpoint() = runTest {
        MockWebServer().use { server ->
            assertEquals(UpdateCheckOutcome.Throttled, controller(server).check(false))
            assertEquals(UpdateCheckOutcome.Throttled, controller(server, debug = true).check(true))
            assertEquals(0, server.requestCount)
        }
    }

    private fun latest(tag: String = "v1.1.12", history: String = "[]") = MockResponse().setBody(
        """{"id":1,"tag_name":"$tag","history":$history,
            "body":"# 渡鸦 $tag\n- **新增跳章**\n- 优化目录\n\n支持 Android 7.0 及以上",
            "assets":[{"id":101,"name":"raven-release.apk","size":3}]}""",
    )

    private fun CoroutineScope.controller(
        server: MockWebServer,
        updatesDir: File = tempFolder.newFolder(),
        debug: Boolean = false,
        mirror: String? = null,
        now: Long = 1_000L,
    ): StartupUpdateController {
        val client = RavenHttpClient()
        val updater = RavenUpdater(
            appInfo = RavenAppInfo("1.1.7", 1L, debug, "com.raven.app", mirrorReleasesApiBaseUrl = mirror),
            metadataClient = client,
            downloadClient = client,
            updatesDir = updatesDir,
            signatureVerifier = object : ApkSignatureVerifier {
                override fun verify(apkFile: File, releaseTag: String) {
                    if (apkFile.readText() != "apk") throw UpdateVerificationException("签名无效")
                }
            },
            usableSpaceBytes = { Long.MAX_VALUE },
            clockMs = { now },
            releasesApiBaseUrlOverride = server.url("/releases").toString(),
        )
        return StartupUpdateController(this, updater)
    }
}
