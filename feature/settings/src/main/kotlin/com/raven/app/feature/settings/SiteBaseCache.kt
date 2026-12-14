package com.raven.app.feature.settings

import com.raven.app.core.network.HostPacer
import java.io.File
import okhttp3.OkHttpClient

/** The pin comes from the signed APK, never from a mutable index or a network response. */
class SiteBaseCache(
    client: OkHttpClient,
    pacer: HostPacer,
    private val folder: File,
    private val pin: String,
    siteRoot: String = RavenAppInfo.DEFAULT_MIRROR_RELEASES_API_BASE_URL.substringBeforeLast('/') + "/sites",
) {
    private val endpoint = "$siteRoot/packages/$pin.dex"
    private val channel = SignedChannel(client, pacer, endpoint)
    val file = folder.resolve("$pin.dex")

    init {
        require(pin.matches(Regex("[0-9a-f]{64}")))
    }

    suspend fun verifiedBytes(): ByteArray {
        if (file.isFile && file.length() in 1L..MAX_BYTES.toLong() && !file.canWrite()) {
            val cached = file.readBytes()
            if (channelDigest(cached) == pin) return cached
        }
        val download = channel.fetch(endpoint, MAX_BYTES)
        require(download.code == 200 && channelDigest(download.bytes) == pin) { "Invalid site baseline" }
        check(folder.isDirectory || folder.mkdirs())
        val stage = File.createTempFile("base-", ".tmp", folder)
        try {
            stage.outputStream().use { stream ->
                check(stage.setReadOnly())
                stream.write(download.bytes)
                stream.fd.sync()
            }
            if (!stage.renameTo(file)) {
                // Some filesystems cannot overwrite a read-only corrupt entry with rename.
                check(file.isFile && file.delete() && stage.renameTo(file))
            }
        } finally {
            if (stage.exists()) check(stage.delete())
        }
        return download.bytes
    }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}
