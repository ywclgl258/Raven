package com.raven.app.feature.settings

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Non-blocking, exception-safe 7-day throttled background sync invoked on app startup.
 */
suspend fun EhTagTranslationSyncer.syncIfDue(nowMs: Long = clockMs()): TagSyncResult = try {
    val settings = preferencesRepository.currentSettings()
    if (!settings.tagDictAutoSync) {
        TagSyncResult.Skipped("已关闭每周自动更新")
    } else if (
        settings.tagDictUpdatedAt > 0L &&
        nowMs >= settings.tagDictUpdatedAt &&
        (nowMs - settings.tagDictUpdatedAt) < EhTagTranslationSyncer.AUTO_SYNC_INTERVAL_MS
    ) {
        TagSyncResult.Skipped("距离上次同步未满 7 天")
    } else {
        syncNow(nowMs = nowMs)
    }
} catch (ce: CancellationException) {
    throw ce
} catch (e: Throwable) {
    TagSyncResult.Error(
        message = e.message?.takeIf(String::isNotBlank) ?: "自动同步词库失败",
        cause = e,
    )
}

internal fun EhTagTranslationSyncer.userAgent(): String = "Raven/${appInfo.versionName} (Android)"

internal suspend fun readTagPackBytes(
    input: java.io.InputStream,
    maxBytes: Int,
): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(32 * 1024)
    var total = 0
    val coroutineCtx = currentCoroutineContext()
    input.use { stream ->
        while (true) {
            coroutineCtx.ensureActive()
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("社区词库体积超出安全上限（$maxBytes 字节）")
            }
            out.write(buffer, 0, read)
        }
    }
    return out.toByteArray()
}
