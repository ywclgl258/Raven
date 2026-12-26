package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.network.executeExternalPublicGet
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Request

sealed interface TagSyncResult {
    data class Updated(
        val releaseTag: String,
        val entryCount: Int,
        val etag: String,
    ) : TagSyncResult

    data class NotModified(
        val releaseTag: String,
        val entryCount: Int,
    ) : TagSyncResult

    data class Skipped(
        val reason: String,
    ) : TagSyncResult

    data class Error(
        val message: String,
        val cause: Throwable? = null,
    ) : TagSyncResult
}

/**
 * Automatic & on-demand EhTagTranslation community Chinese tag pack synchronizer.
 *
 * Security & networking guarantees:
 * - Reuses Koin's `NetworkQualifiers.API` [RavenHttpClient] (follows system proxy, never sends site
 *   cookies or Bearer tokens to GitHub).
 * - Uses `If-None-Match` conditional requests (`304 Not Modified`) and 7-day automatic throttling.
 * - Streams & bounds gzip decompression safely before bulk-saving into Room and hydrating
 *   [TagDictionary] runtime dynamic layers.
 */
class EhTagTranslationSyncer(
    internal val apiClient: RavenHttpClient,
    internal val tagDictionaryRepository: TagDictionaryRepository,
    internal val preferencesRepository: PreferencesRepository,
    internal val appInfo: RavenAppInfo = RavenAppInfo(
        versionName = "0.1.0",
        versionCode = 1L,
        isDebug = false,
        packageName = RavenAppInfo.DEFAULT_PACKAGE_NAME,
    ),
    internal val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    internal val clockMs: () -> Long = System::currentTimeMillis,
    internal val releasesApiBaseUrlOverride: String? = null,
) {
    private val syncMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    internal val releasesBaseUrl: String
        get() = (releasesApiBaseUrlOverride ?: DEFAULT_RELEASES_API_BASE_URL).trimEnd('/')

    /**
     * Fetches the latest EhTagTranslation release (`db.text.json.gz`, fallback `db.text.json`),
     * parses all entries, replaces Room's `COMMUNITY_EHTAG` table, and hydrates runtime [TagDictionary].
     */
    suspend fun syncNow(nowMs: Long = clockMs()): TagSyncResult {
        if (!syncMutex.tryLock()) {
            return TagSyncResult.Skipped("正在同步社区词库，请稍候")
        }
        return try {
            withContext(dispatchers.io) {
                val settings = preferencesRepository.currentSettings()
                val storedEtag = settings.tagDictEtag.trim()
                val storedReleaseTag = settings.tagDictReleaseTag.trim()
                val existingStats = suspendRunCatching { tagDictionaryRepository.observeStats().first() }.getOrNull()
                val existingCommunityCount = existingStats?.communityCount ?: 0

                val latestUrl = "$releasesBaseUrl/latest"
                val metadataRequestBuilder = Request.Builder()
                    .url(latestUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("Cache-Control", "no-cache")
                    .header("User-Agent", userAgent())
                if (storedEtag.isNotBlank()) {
                    metadataRequestBuilder.header("If-None-Match", storedEtag)
                }

                var metadataEtag = ""
                var fallbackDirectAsset = false
                val releaseDto: GitHubReleaseDto? = executeExternalPublicGet(apiClient, metadataRequestBuilder.build()) { response ->
                    if (response.code == 304) {
                        preferencesRepository.sync.setTagDictUpdatedAt(nowMs)
                        return@withContext TagSyncResult.NotModified(
                            releaseTag = storedReleaseTag,
                            entryCount = existingCommunityCount,
                        )
                    }
                    val body = response.body.string()
                    if ((response.code == 403 || response.code == 404 || response.code == 429) &&
                        releasesApiBaseUrlOverride == null
                    ) {
                        fallbackDirectAsset = true
                        return@executeExternalPublicGet null
                    }
                    if (response.code == 403 || response.code == 429) {
                        val msg = if (body.contains("rate limit", ignoreCase = true)) {
                            "GitHub 请求过于频繁，请稍后重试"
                        } else {
                            "GitHub 拒绝访问 (HTTP ${response.code})，请检查网络或代理设置"
                        }
                        return@withContext TagSyncResult.Error(msg)
                    }
                    if (!response.isSuccessful) {
                        return@withContext TagSyncResult.Error("获取社区词库发布信息失败：HTTP ${response.code}")
                    }
                    metadataEtag = response.header("ETag").orEmpty().trim()
                    json.decodeFromString(GitHubReleaseDto.serializer(), body)
                }

                val remoteTag: String
                val assetName: String
                val downloadUrl: String
                if (fallbackDirectAsset) {
                    remoteTag = "latest"
                    assetName = ASSET_GZIP_NAME
                    downloadUrl = FALLBACK_LATEST_GZIP_URL
                } else {
                    val release = releaseDto
                        ?: return@withContext TagSyncResult.Error("未获取到有效的词库发布元数据")
                    remoteTag = release.tagName.trim().ifBlank { release.name.trim() }

                    if (existingCommunityCount > 0 && remoteTag.isNotEmpty() && remoteTag == storedReleaseTag) {
                        val effectiveEtag = metadataEtag.ifBlank { storedEtag }
                        preferencesRepository.sync.setTagDictSyncState(
                            etag = effectiveEtag,
                            releaseTag = remoteTag,
                            updatedAt = nowMs,
                        )
                        return@withContext TagSyncResult.NotModified(
                            releaseTag = remoteTag,
                            entryCount = existingCommunityCount,
                        )
                    }

                    val selectedAsset = selectDatabaseAsset(release.assets)
                        ?: return@withContext TagSyncResult.Error("当前发布未包含 db.text.json.gz 或 db.text.json 词库文件")

                    assetName = selectedAsset.name
                    downloadUrl = selectedAsset.browserDownloadUrl.trim().ifBlank {
                        if (selectedAsset.id > 0L) "$releasesBaseUrl/assets/${selectedAsset.id}" else ""
                    }
                }
                if (downloadUrl.isBlank()) {
                    return@withContext TagSyncResult.Error("社区词库下载地址无效")
                }

                val assetRequestBuilder = Request.Builder()
                    .url(downloadUrl)
                    .header("Accept", "application/octet-stream")
                    .header("User-Agent", userAgent())
                if (storedEtag.isNotBlank()) {
                    assetRequestBuilder.header("If-None-Match", storedEtag)
                }

                var assetEtag = ""
                val rawBytes = executeExternalPublicGet(apiClient, assetRequestBuilder.build()) { response ->
                    if (response.code == 304) {
                        preferencesRepository.sync.setTagDictUpdatedAt(nowMs)
                        return@withContext TagSyncResult.NotModified(
                            releaseTag = remoteTag.ifBlank { storedReleaseTag },
                            entryCount = existingCommunityCount,
                        )
                    }
                    if (!response.isSuccessful) {
                        return@withContext TagSyncResult.Error("下载社区词库失败：HTTP ${response.code}")
                    }
                    assetEtag = response.header("ETag").orEmpty().trim()
                    val body = response.body
                    readTagPackBytes(body.byteStream(), MAX_DOWNLOAD_BYTES)
                }

                val jsonText = decodePayloadText(
                    assetName = assetName,
                    rawBytes = rawBytes,
                )
                val entries = parseEhTagJson(
                    jsonText = jsonText,
                    updatedAt = nowMs,
                    json = json,
                )
                if (entries.isEmpty()) {
                    return@withContext TagSyncResult.Error("解析社区词库结果为空，已保留原有词典")
                }

                val savedCount = tagDictionaryRepository.replaceCommunityTranslations(entries)
                tagDictionaryRepository.hydrateRuntimeDictionary()

                val finalEtag = assetEtag.ifBlank { metadataEtag }.ifBlank { storedEtag }
                preferencesRepository.sync.setTagDictSyncState(
                    etag = finalEtag,
                    releaseTag = remoteTag,
                    updatedAt = nowMs,
                )

                TagSyncResult.Updated(
                    releaseTag = remoteTag,
                    entryCount = savedCount,
                    etag = finalEtag,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            TagSyncResult.Error(
                message = e.message?.takeIf(String::isNotBlank) ?: "同步社区词库失败，请检查网络连接",
                cause = e,
            )
        } finally {
            syncMutex.unlock()
        }
    }

    companion object {
        const val DEFAULT_RELEASES_API_BASE_URL: String =
            "https://api.github.com/repos/EhTagTranslation/Database/releases"
        const val FALLBACK_LATEST_GZIP_URL: String =
            "https://github.com/EhTagTranslation/Database/releases/latest/download/db.text.json.gz"
        const val AUTO_SYNC_INTERVAL_MS: Long = 7L * 24L * 60L * 60L * 1_000L
    }
}
