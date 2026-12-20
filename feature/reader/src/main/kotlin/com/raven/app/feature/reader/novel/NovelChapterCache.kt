package com.raven.app.feature.reader.novel

import android.content.Context
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.LruCache
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

@Serializable
data class NovelChapterProgress(
    val percent: Int = 0,
    val blockIndex: Int = 0,
    val updatedAt: Long = 0L,
)

@Serializable
data class NovelDetailSnapshot(
    val url: String,
    val authEpoch: Long = 0L,
    val pluginVersion: Long = 0L,
    val savedAtMs: Long,
    val detail: NovelDetail,
)

class NovelChapterCache(
    private val cacheRoot: File,
    private val detailRoot: File = File(cacheRoot, "details"),
    /** Offline download roots (`StorageLayout.novelDir`) searched after the transient cache. */
    private val extraRoots: () -> List<File> = { emptyList() },
) {
    constructor(context: Context) : this(context, { emptyList() })

    constructor(context: Context, extraRoots: () -> List<File>) :
        this(File(context.filesDir, "novel_cache"), File(context.cacheDir, "novel-details"), extraRoots)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val progressMapSerializer = MapSerializer(String.serializer(), NovelChapterProgress.serializer())
    private val detailMemory = LruCache<String, NovelDetailSnapshot>(maxEntries = 32, ttlMs = MEMORY_DETAIL_TTL_MS)

    fun readDetailSnapshot(
        siteId: SiteId,
        novelId: String,
        url: String,
        authEpoch: Long = 0L,
        pluginVersion: Long = 0L,
        incognito: Boolean = false,
        allowDisk: Boolean = true,
        maxAgeMs: Long = DISK_DETAIL_TTL_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): NovelDetailSnapshot? {
        val memKey = memoryKey(siteId, novelId)
        if (incognito) {
            discardDetailSnapshot(siteId, novelId)
            return null
        }
        detailMemory.get(memKey)?.let { cached ->
            if (cached.matches(url, authEpoch, pluginVersion, nowMs, maxAgeMs)) return cached
            detailMemory.remove(memKey)
        }
        val file = detailFile(siteId, novelId)
        if (!allowDisk || !file.isFile || file.length() !in 1L..MAX_DETAIL_BYTES) return null
        val decoded = runCatching {
            json.decodeFromString(NovelDetailSnapshot.serializer(), file.readText())
        }.onFailure { err ->
            RavenLog.w(TAG, "Discarding unreadable novel detail snapshot (${err.javaClass.simpleName})")
            file.delete()
        }.getOrNull() ?: return null
        if (!decoded.matches(url, authEpoch, pluginVersion, nowMs, maxAgeMs)) {
            file.delete()
            return null
        }
        detailMemory.put(memKey, decoded)
        return decoded
    }

    private fun discardDetailSnapshot(siteId: SiteId, novelId: String) {
        detailMemory.remove(memoryKey(siteId, novelId))
        detailFile(siteId, novelId).delete()
    }

    fun writeDetailSnapshot(
        siteId: SiteId,
        novelId: String,
        snapshot: NovelDetailSnapshot,
        incognito: Boolean = false,
        allowDisk: Boolean = true,
    ) {
        if (incognito) return discardDetailSnapshot(siteId, novelId)
        detailMemory.put(memoryKey(siteId, novelId), snapshot)
        if (!allowDisk) return
        val target = detailFile(siteId, novelId)
        runCatching {
            val encoded = json.encodeToString(NovelDetailSnapshot.serializer(), snapshot)
            AtomicFiles.writeSnapshot(target, encoded, MAX_DETAIL_BYTES, MAX_DETAIL_FILES)
        }.onFailure { err -> RavenLog.w(TAG, "Failed to write novel detail snapshot", err) }
    }

    fun readChapter(siteId: SiteId, novelId: String, chapterId: String): NovelChapterContent? {
        val candidates = listOf(chapterFile(siteId, novelId, chapterId)) +
            extraRoots().map { root -> chapterFile(root, siteId, novelId, chapterId) }
        for (file in candidates) {
            if (!file.isFile) continue
            val decoded = runCatching {
                json.decodeFromString(NovelChapterContent.serializer(), file.readText())
            }.onFailure { err ->
                RavenLog.w(TAG, "Failed to read cached chapter ${file.name}", err)
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return null
    }

    fun writeChapter(content: NovelChapterContent) {
        val target = chapterFile(content.siteId, content.novelId, content.chapterId)
        runCatching {
            AtomicFiles.writeText(target, json.encodeToString(NovelChapterContent.serializer(), content))
        }.onFailure { err -> RavenLog.w(TAG, "Failed to write cached chapter", err) }
    }

    fun cachedChapterIds(siteId: SiteId, novelId: String): Set<String> {
        val ids = LinkedHashSet<String>()
        (listOf(cacheRoot) + extraRoots()).forEach { root ->
            novelDir(root, siteId, novelId).listFiles().orEmpty()
                .asSequence()
                .filter { it.isFile && it.name.startsWith(CHAPTER_PREFIX) && it.name.endsWith(JSON_SUFFIX) }
                .mapNotNull { file ->
                    file.name.removePrefix(CHAPTER_PREFIX).removeSuffix(JSON_SUFFIX).takeIf(String::isNotBlank)
                }
                .forEach(ids::add)
        }
        return ids
    }

    fun clearNovelCache(siteId: SiteId, novelId: String) {
        discardDetailSnapshot(siteId, novelId)
        val dir = novelDir(siteId, novelId)
        if (!dir.isDirectory) return
        dir.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith(CHAPTER_PREFIX) && it.name.endsWith(JSON_SUFFIX) }
            .forEach { it.delete() }
    }

    @Synchronized
    fun readProgressMap(siteId: SiteId, novelId: String): Map<String, NovelChapterProgress> {
        val file = progressFile(siteId, novelId)
        if (!file.isFile) return emptyMap()
        return runCatching {
            json.decodeFromString(progressMapSerializer, file.readText())
        }.onFailure { err ->
            RavenLog.w(TAG, "Failed to read novel progress map", err)
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    fun saveChapterProgress(
        siteId: SiteId,
        novelId: String,
        chapterId: String,
        percent: Int,
        blockIndex: Int,
    ) {
        val file = progressFile(siteId, novelId)
        val next = readProgressMap(siteId, novelId).toMutableMap()
        next[sanitizeToken(chapterId)] = NovelChapterProgress(
            percent = percent.coerceIn(0, 100),
            blockIndex = blockIndex.coerceAtLeast(0),
            updatedAt = System.currentTimeMillis(),
        )
        runCatching {
            AtomicFiles.writeText(file, json.encodeToString(progressMapSerializer, next))
        }.onFailure { err -> RavenLog.w(TAG, "Failed to persist novel chapter progress", err) }
    }

    @Synchronized
    fun clearProgress(siteId: SiteId, novelId: String) {
        progressFile(siteId, novelId).delete()
    }

    private fun novelDir(siteId: SiteId, novelId: String): File = novelDir(cacheRoot, siteId, novelId)

    private fun novelDir(root: File, siteId: SiteId, novelId: String): File =
        File(File(root, sanitizeToken(siteId.value)), sanitizeToken(novelId))

    private fun chapterFile(siteId: SiteId, novelId: String, chapterId: String): File =
        chapterFile(cacheRoot, siteId, novelId, chapterId)

    private fun chapterFile(root: File, siteId: SiteId, novelId: String, chapterId: String): File =
        File(novelDir(root, siteId, novelId), "$CHAPTER_PREFIX${sanitizeToken(chapterId)}$JSON_SUFFIX")

    private fun progressFile(siteId: SiteId, novelId: String): File =
        File(novelDir(siteId, novelId), PROGRESS_FILE)

    private fun detailFile(siteId: SiteId, novelId: String): File =
        File(detailRoot, "${StorageRootManager.sha256Hex(memoryKey(siteId, novelId))}.json")

    private fun memoryKey(siteId: SiteId, novelId: String): String = "${siteId.value}\u0000$novelId"

    private fun NovelDetailSnapshot.matches(
        expectedUrl: String,
        expectedAuthEpoch: Long,
        expectedPluginVersion: Long,
        nowMs: Long,
        maxAgeMs: Long,
    ): Boolean = url == expectedUrl &&
        authEpoch == expectedAuthEpoch &&
        pluginVersion == expectedPluginVersion &&
        nowMs - savedAtMs in 0L..maxAgeMs

    private fun sanitizeToken(raw: String): String =
        raw.trim().replace(UNSAFE_CHAR_REGEX, "_").ifEmpty { "default" }

    private companion object {
        const val TAG = "NovelChapterCache"
        const val CHAPTER_PREFIX = "ch_"
        const val JSON_SUFFIX = ".json"
        const val PROGRESS_FILE = "progress.json"
        const val MAX_DETAIL_FILES = 48
        const val MAX_DETAIL_BYTES = 512L * 1024L
        const val MEMORY_DETAIL_TTL_MS = 10L * 60L * 1_000L
        const val DISK_DETAIL_TTL_MS = 7L * 24L * 60L * 60L * 1_000L
        val UNSAFE_CHAR_REGEX = Regex("[^A-Za-z0-9._-]")
    }
}
