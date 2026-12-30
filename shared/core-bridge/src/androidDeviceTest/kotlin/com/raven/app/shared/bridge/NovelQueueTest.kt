package com.raven.app.shared.bridge

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Process
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

/** Two isolated processes use the same v21 fixture. No plugin, app installation or network required. */
@RunWith(AndroidJUnit4::class)
class NovelQueueTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val root = instrumentation.targetContext.cacheDir.resolve("novel-offline-contract")
    private val database = root.resolve("novel.db")
    private val site = "copynovel"
    private val media = "book"
    private val id = "novel-v2-${hash("$site\u0000$media".toByteArray())}"
    private val folder = root.resolve("novel-downloads/$site/${hash(media.toByteArray())}")

    private fun hash(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun open() = RavenCoreBridge.open(database.absolutePath).also { it.configureAudioDownloads(root.absolutePath) }

    private fun seed() {
        check(!root.exists() || root.deleteRecursively())
        check(root.mkdir())
        open().use { bridge ->
            val item = LibraryDownloadModel("import", site, media, "渡鸦", "NOVEL", "COMPLETED", 1f, false, "PRIVATE", 1, folder.absolutePath)
            bridge.saveLibraryDownload(item)
            check(runCatching { bridge.saveLibraryDownload(item.copy(id = id)) }.isFailure)
        }
        check(folder.mkdirs())
        val bytes = ByteArrayOutputStream().use { out ->
            val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            bitmap.recycle()
            out.toByteArray()
        }
        root.resolve("image.png").writeBytes(bytes)
        val revision = StringBuilder()
        val units = listOf("雨", "晴").mapIndexed { i, title ->
            val key = "v-e$i"
            val source = hash("chapter-$i".toByteArray())
            revision.append("$key\u0000$title\u0000$source\u0000")
            val blocks = JSONArray()
            val prefix = "com.raven.app.core.model.NovelContentBlock."
            for (line in listOf("第一段", "第二段")) {
                blocks.put(JSONObject().put("type", prefix + "Paragraph").put("text", "$title · $line"))
            }
            if (i == 1) {
                val data = Base64.encodeToString(bytes, Base64.NO_WRAP)
                blocks.put(JSONObject().put("type", prefix + "Image").put("url", "data:application/octet-stream;base64,$data"))
            }
            val body = JSONObject().put("siteId", site).put("novelId", media).put("chapterId", key)
                .put("url", "").put("title", title).put("blocks", blocks).toString().toByteArray()
            val name = "ch_$key.json"
            folder.resolve(name).writeBytes(body)
            JSONObject().put("key", key).put("file_name", name).put("label", title)
                .put("completed", true).put("downloaded_bytes", body.size).put("sha256", hash(body)).put("source_sha256", source)
        }
        val manifest = JSONObject().put("site_id", site).put("media_id", media).put("title", "渡鸦")
            .put("kind", "NOVEL").put("units", JSONArray(units))
        folder.resolve("raven-download.json").writeText(manifest.toString())
        SQLiteDatabase.openDatabase(database.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL(
                "UPDATE download_items SET id=?,quality=?,total_units=2,completed_units=2 WHERE id='import'",
                arrayOf(id, hash(revision.toString().toByteArray())),
            )
            db.execSQL("INSERT INTO smart_shelves VALUES('offline','离线未读','OFFLINE_UNSEEN','NOVEL',NULL,0,1,'')")
        }
    }

    @Test
    fun reopenNovelWithIllustrations() = runBlocking {
        val phase = InstrumentationRegistry.getArguments().getString("novelPhase")
        instrumentation.sendStatus(2, Bundle().apply { putInt("novelPid", Process.myPid()) })
        if (phase != "reopen") {
            seed()
            open().use { bridge ->
                val rule = bridge.librarySnapshot().smartShelves.single()
                check(rule.downloadIds.values.single() == id)
                bridge.openDownload(id).use { work ->
                    check(work.route == WorkRoute.LOCAL_READER && work.book == null)
                    val first = bridge.openReader(work)
                    check(first.paragraphs == listOf("雨 · 第一段", "雨 · 第二段"))
                    val next = bridge.openReader(work, first.chapters.last().id)
                    check(next.novelOffer == null && next.totalPages == 3 && next.saveProgress(1))
                    bridge.setSiteIncognito(site, true)
                    check(!first.saveProgress(0))
                    bridge.setSiteIncognito(site, false)
                }
            }
        }
        if (phase != "write") {
            try {
                open().use { bridge ->
                    check(bridge.librarySnapshot().smartShelves.single().matches.isEmpty())
                    bridge.openDownload(id).use { work ->
                        val chapter = bridge.openReader(work)
                        check(chapter.resumeIndex == 1 && chapter.chapter?.id == "book:v-e1")
                        check(chapter.paragraphs[1] == "晴 · 第二段")
                        val key = chapter.pageUrls.single()
                        check(chapter.readImage(key, false, false).contentEquals(root.resolve("image.png").readBytes()))
                        bridge.setSiteHidden(site, true)
                        verifyRejected { chapter.readImage(key, false, false) }
                        verifyRejected { bridge.openReader(work) }
                        bridge.setSiteHidden(site, false)
                        val file = folder.resolve("ch_v-e1.json")
                        file.writeBytes(file.readBytes().apply { this[0] = 0 })
                        verifyRejected { bridge.openReader(work) }
                    }
                }
            } finally {
                check(root.deleteRecursively())
            }
        }
    }

    private suspend fun verifyRejected(block: suspend () -> Unit) {
        val failure = runCatching { block() }.exceptionOrNull()
        if (failure is CancellationException) throw failure
        check(failure != null)
    }
}
