package com.raven.app.feature.reader.novel

import android.content.Context
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.SiteId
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

class NovelChapterCache(
    private val cacheRoot: File,
    /** Offline download roots (`StorageLayout.novelDir`) searched after the transient cache. */
    private val extraRoots: () -> List<File> = { emptyList() },
) {
    constructor(context: Context) : this(File(context.filesDir, "novel_cache"))

    constructor(context: Context, extraRoots: () -> List<File>) :
        this(File(context.filesDir, "novel_cache"), extraRoots)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val progressMapSerializer = MapSerializer(String.serializer(), NovelChapterProgress.serializer())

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
        val dir = novelDir(content.siteId, content.novelId).apply { mkdirs() }
        val target = chapterFile(content.siteId, content.novelId, content.chapterId)
        val temp = File(dir, "${target.name}.tmp")
        runCatching {
            temp.writeText(json.encodeToString(NovelChapterContent.serializer(), content))
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                target.writeText(temp.readText())
                temp.delete()
            }
        }.onFailure { err ->
            RavenLog.w(TAG, "Failed to write cached chapter ${content.chapterId}", err)
            temp.delete()
        }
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
        val dir = novelDir(siteId, novelId).apply { mkdirs() }
        val file = progressFile(siteId, novelId)
        val temp = File(dir, "${file.name}.tmp")
        val next = readProgressMap(siteId, novelId).toMutableMap()
        next[sanitizeToken(chapterId)] = NovelChapterProgress(
            percent = percent.coerceIn(0, 100),
            blockIndex = blockIndex.coerceAtLeast(0),
            updatedAt = System.currentTimeMillis(),
        )
        runCatching {
            temp.writeText(json.encodeToString(progressMapSerializer, next))
            if (file.exists()) file.delete()
            if (!temp.renameTo(file)) {
                file.writeText(temp.readText())
                temp.delete()
            }
        }.onFailure { err ->
            RavenLog.w(TAG, "Failed to persist novel chapter progress", err)
            temp.delete()
        }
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

    private fun sanitizeToken(raw: String): String =
        raw.trim().replace(UNSAFE_CHAR_REGEX, "_").ifEmpty { "default" }

    private companion object {
        const val TAG = "NovelChapterCache"
        const val CHAPTER_PREFIX = "ch_"
        const val JSON_SUFFIX = ".json"
        const val PROGRESS_FILE = "progress.json"
        val UNSAFE_CHAR_REGEX = Regex("[^A-Za-z0-9._-]")
    }
}
