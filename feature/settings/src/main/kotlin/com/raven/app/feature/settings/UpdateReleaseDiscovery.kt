package com.raven.app.feature.settings

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.executeExternalPublicGet
import com.raven.app.core.sitespi.suspendRunCatching
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Request

internal class UpdateReleaseDiscovery(
    private val client: RavenHttpClient,
    private val appInfo: RavenAppInfo,
    val primaryBaseUrl: String,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    sealed interface Result {
        data class Latest(val release: GitHubReleaseDto, val baseUrl: String) : Result
        data class Unavailable(val message: String) : Result
    }

    suspend fun latest(): Result {
        val failures = mutableListOf<String>()
        for (endpoint in updateEndpoints()) {
            try {
                return Result.Latest(fetchLatestRelease(endpoint), endpoint.baseUrl)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                RavenLog.w(UPDATE_LOG_TAG, "update channel ${endpoint.label} failed", e)
                failures += "${endpoint.label}：${e.message ?: "连接失败"}"
            }
        }
        return Result.Unavailable(failures.joinToString("；").ifBlank { "所有更新通道均不可用" })
    }

    private data class UpdateEndpoint(val label: String, val baseUrl: String)

    private fun updateEndpoints(): List<UpdateEndpoint> = buildList {
        add(UpdateEndpoint("GitHub", primaryBaseUrl))
        mirrorEndpoint()?.let(::add)
    }

    private fun mirrorEndpoint(): UpdateEndpoint? =
        appInfo.mirrorReleasesApiBaseUrl?.trim()?.trimEnd('/')
            ?.takeIf { it.isNotEmpty() && it != primaryBaseUrl }
            ?.let { UpdateEndpoint("VPS 备用通道", it) }

    fun downloadUrl(release: RavenReleaseInfo): String {
        val base = release.sourceBaseUrl ?: primaryBaseUrl
        return release.asset.downloadUrl.toHttpUrlOrNull()
            ?.takeIf { base == primaryBaseUrl && it == githubAssetUrl(release) }
            ?.toString() ?: "$base/assets/${release.asset.assetId}"
    }

    private fun githubAssetUrl(release: RavenReleaseInfo): HttpUrl = HttpUrl.Builder()
        .scheme("https").host("github.com")
        .addPathSegment(appInfo.githubOwner).addPathSegment(appInfo.githubRepo)
        .addPathSegments("releases/download")
        .addPathSegment(release.tagName).addPathSegment(release.asset.fileName)
        .build()

    suspend fun matchingMirror(release: RavenReleaseInfo): RavenReleaseInfo? {
        if (release.sourceBaseUrl != primaryBaseUrl) return null
        val mirror = mirrorEndpoint() ?: return null
        return try {
            val dto = fetchLatestRelease(mirror)
            if (dto.tagName.trim() != release.tagName || dto.draft || dto.prerelease) return null
            val original = release.asset
            val row = dto.assets.singleOrNull { it.name == original.fileName && it.size == original.sizeBytes }
                ?: return null
            val candidate = RavenReleaseAsset.fromDto(dto.id, row)
            val hash = candidate.expectedSha256 ?: return null
            if (original.expectedSha256 != null && hash != original.expectedSha256) return null
            release.copy(releaseId = dto.id, asset = candidate, cachedApk = null, sourceBaseUrl = mirror.baseUrl)
        } catch (error: IOException) {
            RavenLog.w(UPDATE_LOG_TAG, "update mirror unavailable", error)
            null
        } catch (error: IllegalArgumentException) {
            RavenLog.w(UPDATE_LOG_TAG, "invalid update mirror metadata", error)
            null
        }
    }

    suspend fun history(release: RavenReleaseInfo, previous: ReleaseHistory): ReleaseHistory {
        val history = ReleaseHistoryBuilder(appInfo.versionName, release.tagName, previous.versions)
        val complete = suspendRunCatching {
            fetchHistoryPages(history)
        }.onFailure { RavenLog.w(UPDATE_LOG_TAG, "release history unavailable", it) }.getOrDefault(false)
        if (complete || release.sourceBaseUrl != primaryBaseUrl) return history.build(complete)
        val endpoint = mirrorEndpoint() ?: return history.build(complete = false)
        val mirror = suspendRunCatching { fetchLatestRelease(endpoint) }
            .onFailure { RavenLog.w(UPDATE_LOG_TAG, "mirror history unavailable", it) }
            .getOrNull() ?: return history.build(complete = false)
        if (mirror.draft || mirror.prerelease) return history.build(complete = false)
        history.add(mirror)
        return history.build(history.includesInstalledVersion && mirror.tagName.trim() == release.tagName)
    }

    private suspend fun fetchHistoryPages(history: ReleaseHistoryBuilder): Boolean {
        for (page in 1..MAX_HISTORY_PAGES) {
            val url = "$primaryBaseUrl?per_page=$HISTORY_PAGE_SIZE&page=$page"
            val entries = json.decodeFromString<List<ReleaseNotesDto>>(fetchMetadata(url, "GitHub"))
            history.add(entries)
            if (history.includesInstalledVersion || entries.size < HISTORY_PAGE_SIZE) return true
        }
        return false
    }

    private suspend fun fetchLatestRelease(endpoint: UpdateEndpoint): GitHubReleaseDto =
        json.decodeFromString(GitHubReleaseDto.serializer(), fetchMetadata("${endpoint.baseUrl}/latest", endpoint.label))

    private suspend fun fetchMetadata(url: String, label: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json, application/json")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "Raven/${appInfo.versionName} (Android)")
            .build()
        return executeExternalPublicGet(client, request) { response ->
            if (response.code == 403 || response.code == 429) {
                throw IOException("$label 请求受限 (HTTP ${response.code})")
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }
            val body = response.body
            val source = body.source()
            val limit = RavenUpdater.MAX_METADATA_BYTES
            if (body.contentLength() > limit || source.request(limit + 1L)) {
                throw IOException("发布清单超过大小上限")
            }
            source.readUtf8()
        }
    }

    private companion object {
        const val HISTORY_PAGE_SIZE = 20
        const val MAX_HISTORY_PAGES = 50
    }
}

internal fun isNewerReleaseTag(remoteTag: String, currentVersion: String): Boolean {
    val remote = parseSemVer(remoteTag) ?: return false
    val current = parseSemVer(currentVersion) ?: return false
    return remote > current
}

internal fun chooseReleaseAsset(
    assets: List<GitHubReleaseAssetDto>,
    compatibilityMode: Boolean,
    supportedAbis: List<String>,
): GitHubReleaseAssetDto? {
    val apkCandidates = assets.filter { asset ->
        val lower = asset.name.lowercase(Locale.ROOT)
        asset.id > 0L &&
            asset.size in 1L..RavenUpdater.MAX_APK_BYTES &&
            lower.endsWith(".apk") &&
            !lower.contains("debug")
    }
    if (apkCandidates.isEmpty()) return null

    val compatible = if (compatibilityMode) apkCandidates.filter { isCompatPackageName(it.name) } else emptyList()
    val regular = apkCandidates.filterNot { isCompatPackageName(it.name) }
    return bestAbiAsset(compatible, supportedAbis) ?: bestAbiAsset(regular, supportedAbis)
}

private val KNOWN_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

private fun bestAbiAsset(candidates: List<GitHubReleaseAssetDto>, supportedAbis: List<String>): GitHubReleaseAssetDto? {
    val normalizedAbis = supportedAbis.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
    for (abi in normalizedAbis) {
        candidates.firstOrNull { asset ->
            val name = asset.name.lowercase(Locale.ROOT)
            KNOWN_ABIS.firstOrNull { name.contains(it) } == abi
        }?.let { return it }
    }

    candidates.firstOrNull { it.name.lowercase(Locale.ROOT).contains("universal") }?.let { return it }
    candidates.firstOrNull { asset ->
        val lower = asset.name.lowercase(Locale.ROOT)
        KNOWN_ABIS.none { abi -> lower.contains(abi) }
    }?.let { return it }

    return if (normalizedAbis.isEmpty()) candidates.firstOrNull() else null
}

private fun isCompatPackageName(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    return lower.contains("-compat") || lower.contains("_compat")
}

internal data class ParsedVersion(val numbers: List<Int>, val prerelease: String?) : Comparable<ParsedVersion> {
    override fun compareTo(other: ParsedVersion): Int {
        for (i in 0 until maxOf(numbers.size, other.numbers.size)) {
            val result = numbers.getOrElse(i) { 0 }.compareTo(other.numbers.getOrElse(i) { 0 })
            if (result != 0) return result
        }
        if (prerelease == other.prerelease) return 0
        if (prerelease == null) return 1
        if (other.prerelease == null) return -1
        return comparePrerelease(prerelease, other.prerelease)
    }
}

internal fun parseSemVer(raw: String): ParsedVersion? {
    val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
    if (cleaned.isEmpty()) return null
    val dashIdx = cleaned.indexOf('-')
    val numericPart = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
    val prePart = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).trim().takeIf { it.isNotEmpty() } else null
    val segments = numericPart.split('.').map { it.toIntOrNull()?.takeIf { number -> number >= 0 } ?: return null }
    return ParsedVersion(numbers = segments, prerelease = prePart)
}

private fun comparePrerelease(a: String, b: String): Int {
    val partsA = a.split('.', '-', '_').filter { it.isNotEmpty() }
    val partsB = b.split('.', '-', '_').filter { it.isNotEmpty() }
    val max = maxOf(partsA.size, partsB.size)
    for (i in 0 until max) {
        val pa = partsA.getOrNull(i) ?: return -1
        val pb = partsB.getOrNull(i) ?: return 1
        val na = pa.toIntOrNull()
        val nb = pb.toIntOrNull()
        val cmp = when {
            na != null && nb != null -> na.compareTo(nb)
            else -> pa.lowercase(Locale.ROOT).compareTo(pb.lowercase(Locale.ROOT))
        }
        if (cmp != 0) return cmp
    }
    return 0
}
