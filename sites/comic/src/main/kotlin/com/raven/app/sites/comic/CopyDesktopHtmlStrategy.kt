package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteRequestKind
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import com.raven.app.core.sitespi.safeString

/** Desktop web chapter transport and image payload decoding. */
internal class CopyDesktopHtmlStrategy(
    private val httpClient: HttpClientAdapter,
    private val json: Json,
) {
    suspend fun loadChapterImages(pathWord: String, uuid: String): List<String> {
        val html = fetchDesktopHtml("/comic/$pathWord/chapter/$uuid")
        val key = KEY_REGEX.find(html)?.groupValues?.get(1)
            ?: throw SiteException.ParseError("拷贝漫画章节密钥缺失", siteId = SiteId.MANGACOPY)
        val contentKey = CONTENT_KEY_REGEX.find(html)?.groupValues?.get(1)
            ?: throw SiteException.ParseError("拷贝漫画章节内容缺失", siteId = SiteId.MANGACOPY)
        if (contentKey.length <= 16) return emptyList()
        val plain = runCatching {
            val cipherText = hexToBytes(contentKey.drop(16))
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
                IvParameterSpec(contentKey.take(16).toByteArray(Charsets.UTF_8)),
            )
            cipher.doFinal(cipherText)
        }.getOrNull() ?: throw SiteException.ParseError("拷贝漫画章节解密失败", siteId = SiteId.MANGACOPY)
        val array = runCatching {
            json.parseToJsonElement(String(plain, Charsets.UTF_8)).jsonArray
        }.getOrNull() ?: throw SiteException.ParseError("拷贝漫画图页数据格式异常", siteId = SiteId.MANGACOPY)
        return array.mapNotNull { element ->
            (element as? JsonObject)?.safeString("url")?.takeIf { it.isNotBlank() }
        }
    }

    private suspend fun fetchDesktopHtml(path: String): String {
        var lastError: SiteException? = null
        for (host in WEB_HOSTS) {
            val url = "https://$host$path"
            try {
                val response = httpClient.getText(
                    url = url,
                    siteId = SiteId.MANGACOPY,
                    kind = SiteRequestKind.PAGE,
                    headers = mapOf(
                        "User-Agent" to SiteNetworkProfile.DESKTOP_WINDOWS_UA,
                        "Referer" to "https://$host/",
                        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                    ),
                )
                if (response.isSuccessful) return response.bodyText()
                lastError = SiteException.Network(
                    message = "拷贝漫画章节页请求失败：HTTP ${response.code}",
                    siteId = SiteId.MANGACOPY,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SiteException) {
                lastError = e
            } catch (e: Exception) {
                lastError = SiteException.Network(
                    message = "拷贝漫画网络请求失败：${e.message ?: "未知错误"}",
                    siteId = SiteId.MANGACOPY,
                    cause = e,
                )
            }
        }
        throw lastError ?: SiteException.Network("拷贝漫画章节页不可用", siteId = SiteId.MANGACOPY)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Invalid hex length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private companion object {
        val WEB_HOSTS = listOf(
            "www.mangacopy.com",
            "www.copy4000.com",
            "www.copy5000.com",
            "www.copy3000.com",
            "www.copy20.com",
            "copymanga.fun",
        )

        val KEY_REGEX = Regex("""var cct = '([^']*)'""")
        val CONTENT_KEY_REGEX = Regex("""var contentKey = '([^']*)'""")
    }
}
