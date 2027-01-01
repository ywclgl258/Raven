package com.raven.app.core.network

import android.content.Context
import com.raven.app.core.common.log.RavenLog
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Built-in DNS-over-HTTPS presets using standard DNS JSON APIs. */
enum class DohPreset(
    val key: String,
    val title: String,
    val url: String,
    val bootstrapIps: List<String>,
) {
    OFF("off", "关闭（系统 DNS）", "", emptyList()),
    ALIDNS("alidns", "AliDNS", "https://dns.alidns.com/resolve", listOf("223.5.5.5", "223.6.6.6")),
    DNSPOD("dnspod", "DNSPod", "https://doh.pub/dns-query", listOf("1.12.12.12", "120.53.53.53")),
    CLOUDFLARE("cloudflare", "Cloudflare", "https://cloudflare-dns.com/dns-query", listOf("1.1.1.1", "1.0.0.1")),
    ;

    companion object {
        fun fromKey(raw: String?): DohPreset =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: OFF
    }
}

data class DohProbeResult(
    val preset: DohPreset,
    val hostname: String,
    val addresses: List<String>,
    val latencyMs: Long,
    val error: String? = null,
)

private val IPV4_LITERAL_REGEX = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")

internal fun shouldBypassDoh(hostname: String): Boolean {
    val host = hostname.trim().trimEnd('.').lowercase(Locale.ROOT)
    if (host.isEmpty() || '.' !in host) return true
    if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".internal")) return true
    if (':' in host || IPV4_LITERAL_REGEX.matches(host)) return true
    return false
}

internal fun parseDohJsonAddresses(jsonText: String): List<InetAddress> {
    if (jsonText.isBlank()) return emptyList()
    val root = runCatching { Json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull() ?: return emptyList()
    val answers = root["Answer"] as? JsonArray ?: return emptyList()
    val ipv4 = LinkedHashSet<InetAddress>()
    val ipv6 = LinkedHashSet<InetAddress>()
    for (item in answers) {
        val entry = item as? JsonObject ?: continue
        val type = (entry["type"] as? JsonPrimitive)?.intOrNull ?: continue
        if (type != 1 && type != 28) continue
        val data = (entry["data"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (data.isEmpty()) continue
        if (!IPV4_LITERAL_REGEX.matches(data) && ':' !in data) continue
        val parsed = runCatching { InetAddress.getByName(data) }.getOrNull() ?: continue
        if (parsed is Inet4Address) ipv4 += parsed else ipv6 += parsed
    }
    return buildList {
        addAll(ipv4)
        addAll(ipv6)
    }
}

/**
 * Optional DNS-over-HTTPS resolver backed by Raven's pure-Rust [RavenHttpClient] transport
 * (zero `OkHttpClient`). Bootstrap IPs break resolver recursion, and failed lookups cleanly fall
 * back to [systemDelegate].
 */
class ConfigurableDohDns(
    context: Context? = null,
    private val systemDelegate: Dns = Dns.SYSTEM,
    private val onPresetChanged: () -> Unit = {},
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val fetcher: ((DohPreset, String) -> String)? = null,
) : Dns {
    private val settingFile = context?.applicationContext?.let { File(it.noBackupFilesDir, SETTING_FILE_NAME) }
    private val _preset = MutableStateFlow(readPersistedPreset())
    val preset: StateFlow<DohPreset> = _preset.asStateFlow()

    @Volatile
    private var changeListener: (() -> Unit)? = null

    private val clientCache = HashMap<DohPreset, RavenHttpClient>()

    fun setOnPresetChanged(listener: () -> Unit) {
        changeListener = listener
    }

    fun setPreset(next: DohPreset) {
        if (next == _preset.value) return
        savePreset(next)
        _preset.value = next
        onPresetChanged()
        changeListener?.invoke()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val active = _preset.value
        if (active == DohPreset.OFF || shouldBypassDoh(hostname)) {
            return systemDelegate.lookup(hostname)
        }
        val resolved = runCatching { resolveViaDoh(active, hostname) }
            .onFailure { error ->
                RavenLog.w(TAG, "DoH ${active.key} lookup failed (${error.javaClass.simpleName}), falling back to system DNS")
            }
            .getOrNull()
        return if (!resolved.isNullOrEmpty()) resolved else systemDelegate.lookup(hostname)
    }

    /** Executes an explicit diagnostic probe without falling back to system DNS for DoH presets. */
    fun probe(hostname: String, targetPreset: DohPreset = _preset.value): DohProbeResult {
        val start = clockMs()
        return try {
            val addresses = if (targetPreset == DohPreset.OFF) {
                systemDelegate.lookup(hostname)
            } else {
                resolveViaDoh(targetPreset, hostname).ifEmpty {
                    throw UnknownHostException("未返回有效 IP 记录")
                }
            }
            DohProbeResult(
                preset = targetPreset,
                hostname = hostname,
                addresses = addresses.mapNotNull { it.hostAddress }.distinct(),
                latencyMs = (clockMs() - start).coerceAtLeast(0L),
            )
        } catch (error: Exception) {
            DohProbeResult(
                preset = targetPreset,
                hostname = hostname,
                addresses = emptyList(),
                latencyMs = (clockMs() - start).coerceAtLeast(0L),
                error = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName,
            )
        }
    }

    private fun resolveViaDoh(targetPreset: DohPreset, hostname: String): List<InetAddress> {
        val body = fetcher?.invoke(targetPreset, hostname) ?: executeDohHttp(targetPreset, hostname)
        return parseDohJsonAddresses(body)
    }

    private fun executeDohHttp(targetPreset: DohPreset, hostname: String): String {
        val endpoint = targetPreset.url.toHttpUrl().newBuilder()
            .addQueryParameter("name", hostname.trim())
            .addQueryParameter("type", "A")
            .build()
        val request = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/dns-json")
            .get()
            .build()
        return clientFor(targetPreset).open(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("DoH HTTP ${response.code}")
            }
            response.body.string()
        }
    }

    @Synchronized
    private fun clientFor(targetPreset: DohPreset): RavenHttpClient =
        clientCache.getOrPut(targetPreset) {
            val endpointHost = targetPreset.url.toHttpUrl().host
            val bootstrap = targetPreset.bootstrapIps.mapNotNull { ip ->
                runCatching { InetAddress.getByName(ip) }.getOrNull()
            }
            RavenHttpClient(
                connectTimeoutMillis = 4_000,
                readTimeoutMillis = 5_000,
                callTimeoutMillis = 6_000,
                followRedirects = false,
                followSslRedirects = false,
                retryOnConnectionFailure = false,
                dns = Dns { host ->
                    if (host.equals(endpointHost, ignoreCase = true) && bootstrap.isNotEmpty()) {
                        bootstrap
                    } else {
                        systemDelegate.lookup(host)
                    }
                },
            )
        }

    private fun readPersistedPreset(): DohPreset {
        val file = settingFile ?: return DohPreset.OFF
        return runCatching {
            if (file.exists()) DohPreset.fromKey(file.readText()) else DohPreset.OFF
        }.getOrDefault(DohPreset.OFF)
    }

    private fun savePreset(value: DohPreset) {
        val file = settingFile ?: return
        val temp = File("${file.path}.tmp")
        runCatching {
            temp.outputStream().use {
                it.write(value.key.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            if (!temp.renameTo(file)) throw IOException("Could not replace DoH preset")
        }.onFailure { error ->
            temp.delete()
            RavenLog.w(TAG, "Cannot persist DoH preset", error)
        }
    }

    private companion object {
        const val TAG = "DohDns"
        const val SETTING_FILE_NAME = "doh_preset"
    }
}
