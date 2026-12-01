package com.raven.app.core.media.download

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.model.MediaItem
import java.io.File
import java.io.FileOutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

/** Persistence backend for [PlaybackQueueStore]. */
interface PlaybackQueuePersistence {
    fun load(): PlaybackQueueSession?
    fun save(session: PlaybackQueueSession?)
}

class InMemoryPlaybackQueuePersistence : PlaybackQueuePersistence {
    @Volatile
    private var stored: PlaybackQueueSession? = null

    override fun load(): PlaybackQueueSession? = stored

    override fun save(session: PlaybackQueueSession?) {
        stored = session
    }
}

@OptIn(ExperimentalSerializationApi::class)
class AtomicFilePlaybackQueuePersistence(
    private val file: File,
) : PlaybackQueuePersistence {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): PlaybackQueueSession? {
        if (!file.isFile) return null
        return runCatching {
            file.inputStream().buffered().use { input ->
                json.decodeFromStream(PlaybackQueueSession.serializer(), input).also { it.requireValidPosition() }
            }
        }.onFailure { RavenLog.w("PlaybackQueueStore", "Unable to load playback queue", it) }.getOrNull()
    }

    override fun save(session: PlaybackQueueSession?) {
        if (session == null) {
            file.delete()
            return
        }
        session.requireValidPosition()
        AtomicFiles.replace(file) { temp ->
            FileOutputStream(temp).use { output ->
                val buffered = output.buffered()
                json.encodeToStream(PlaybackQueueSession.serializer(), session, buffered)
                buffered.flush()
                output.fd.sync()
            }
        }
    }

    private fun PlaybackQueueSession.requireValidPosition() {
        require((items.size <= PlaybackQueueStore.MAX_QUEUE_ITEMS) && (currentIndex in items.indices)) {
            "播放队列条目数或当前位置无效"
        }
    }
}

/** Keeps the existing JSON array format and rejects excess items before decoding them. */
internal object PlaybackQueueItemsSerializer : KSerializer<List<MediaItem>> {
    private val itemSerializer = MediaItem.serializer()
    private val listSerializer = ListSerializer(itemSerializer)
    override val descriptor = listSerializer.descriptor

    override fun serialize(encoder: Encoder, value: List<MediaItem>) = listSerializer.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<MediaItem> = decoder.decodeStructure(descriptor) {
        buildList {
            while (true) {
                val index = decodeElementIndex(descriptor)
                if (index == CompositeDecoder.DECODE_DONE) break
                if (index != size || size >= PlaybackQueueStore.MAX_QUEUE_ITEMS) {
                    throw SerializationException("播放队列条目数无效或超过 ${PlaybackQueueStore.MAX_QUEUE_ITEMS}")
                }
                add(decodeSerializableElement(descriptor, index, itemSerializer))
            }
        }
    }
}
