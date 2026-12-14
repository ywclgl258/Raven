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
    siteRoot: String = GITHUB_SITE_ROOT,
    fallbackRoot: String? = VPS_SITE_ROOT.takeIf { siteRoot == GITHUB_SITE_ROOT },
) {
    private val sources = SiteSources(client, pacer, "$siteRoot/packages/$pin.dex",
        fallbackRoot?.let { "$it/packages/$pin.dex" })
    val file = folder.resolve("$pin.dex")

    init {
        require(pin.matches(Regex("[0-9a-f]{64}")))
    }

    suspend fun verifiedBytes(): ByteArray {
        if (file.isFile && file.length() in 1L..MAX_BYTES.toLong() && !file.canWrite()) {
            val cached = file.readBytes()
            if (channelDigest(cached) == pin) return cached
        }
        val bytes = requireNotNull(sources.firstAvailable { channel ->
            val download = channel.fetch(channel.manifestUrl.toString(), MAX_BYTES)
            if (download.code == 404) return@firstAvailable null
            require(download.code == 200 && channelDigest(download.bytes) == pin) { "Invalid site baseline" }
            download.bytes
        }) { "Missing site baseline" }
        check(folder.isDirectory || folder.mkdirs())
        val stage = File.createTempFile("base-", ".tmp", folder)
        try {
            stage.outputStream().use { stream ->
                check(stage.setReadOnly())
                stream.write(bytes)
                stream.fd.sync()
            }
            if (!stage.renameTo(file)) {
                // Some filesystems cannot overwrite a read-only corrupt entry with rename.
                check(file.isFile && file.delete() && stage.renameTo(file))
            }
        } finally {
            if (stage.exists()) check(stage.delete())
        }
        return bytes
    }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}
