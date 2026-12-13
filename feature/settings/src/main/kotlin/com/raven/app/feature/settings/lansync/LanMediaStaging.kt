package com.raven.app.feature.settings.lansync

import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Reconnects from the same peer share an authenticated package prefix across process restarts. */
internal object LanMediaStaging {
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private const val PREFIX = "lan-incoming-"
    private val locks = Array(32) { Mutex() }

    suspend fun receive(
        dir: File,
        peerId: String,
        offer: LanMediaOffer,
        knownSource: (SiteId) -> Boolean = { it.isKnown },
        block: suspend (File) -> Unit,
    ) {
        offer.validate(knownSource)
        val key = StorageRootManager.sha256Hex("$peerId|${offer.offerId}")
        pruneExpired(dir)
        lockFor(key).withLock {
            val part = File(dir, "$PREFIX$key.part")
            val tag = File(dir, "${part.name}.sha256")
            var retain = false
            try {
                block(part)
            } catch (e: IOException) {
                retain = currentCoroutineContext().isActive && e !is LanSyncException && tag.isFile
                throw e
            } finally {
                if (!retain) {
                    part.delete()
                    tag.delete()
                }
            }
        }
    }

    private fun lockFor(key: String) = locks[key.take(2).toInt(16) % locks.size]

    private fun pruneExpired(dir: File) {
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        dir.listFiles()?.forEach { file ->
            val key = file.name.removePrefix(PREFIX).substringBefore('.')
            if (!key.isSha256() || file.name !in setOf("$PREFIX$key.part", "$PREFIX$key.part.sha256")) return@forEach
            val lock = lockFor(key)
            if (file.lastModified() >= cutoff || !lock.tryLock()) return@forEach
            try {
                val part = File(dir, "$PREFIX$key.part")
                val tag = File(dir, "${part.name}.sha256")
                if (maxOf(part.lastModified(), tag.lastModified()) < cutoff) {
                    part.delete()
                    tag.delete()
                }
            } finally {
                lock.unlock()
            }
        }
    }
}
