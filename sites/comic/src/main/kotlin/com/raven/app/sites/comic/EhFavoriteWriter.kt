package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaKind
import com.raven.app.core.sitespi.AccountChoice
import com.raven.app.core.sitespi.AccountField
import com.raven.app.core.sitespi.AccountMutation
import com.raven.app.core.sitespi.AccountSnapshot
import com.raven.app.core.sitespi.AccountWriter

internal fun EhSharedEngine.favoriteWriter(): AccountWriter {
    val origin = "https://${descriptor.defaultHost}"
    fun gallery(url: String) = EhSharedEngine.GALLERY_PATH_REGEX.matchEntire(url.removePrefix(origin))
    return AccountWriter(siteId, sessionStore, httpClient, origin, cookies = true, supports = { item ->
        item.kind == MediaKind.COMIC && item.url.startsWith("$origin/") && gallery(item.url)?.groupValues?.get(1) == item.id
    }) { item ->
        val cookies = sessionStore.getCookies(accountSiteId)
        if (!EhSharedEngine.hasValidIdentity(cookies)) invalid()
        val token = gallery(item.url)?.groupValues?.get(2) ?: invalid()
        val path = "/gallerypopups.php?gid=${item.id}&t=$token&act=addfav"
        val body = get(path).bodyText()
        val popup = RustParsers.request(308, {
            text(origin + path)
            text(body)
        }) {
            if (!flag()) invalid()
            val current = text()
            val note = text()
            val submit = text()
            val names = buildMap<String, String> {
                repeat(count(8)) {
                    val id = text()
                    put(id, text().ifBlank { "分组 ${id.toInt() + 1}" })
                }
            }
            val hidden = buildMap<String, String> {
                while (hasRemaining()) put(text(), text())
            }
            FavoritePopup(current, note, submit, names, hidden)
        }
        if (popup == null) invalid()
        val (current, note, submit, names, hidden) = popup
        val saved = current != "favdel"
        val headers = mapOf("Origin" to origin, "Referer" to origin + path)
        fun choice(target: String, label: String): AccountChoice {
            val fields = hidden + mapOf("favcat" to target, "favnote" to note, "submit" to submit, "update" to "1")
            return AccountChoice(target, label, AccountMutation(path, headers = headers, form = fields))
        }
        val choices = buildList<AccountChoice> {
            names.forEach { (key, name) -> add(choice(key, if (saved) "移至「$name」" else "收藏到「$name」")) }
            if (saved) add(choice("favdel", "移出原站收藏"))
        }
        val status = names[current]?.let { "已收藏在「$it」" } ?: "未收藏"
        AccountSnapshot("${cookies["ipb_member_id"]}:${item.id}:$token", listOf(AccountField("group", current, status, choices)))
    }
}

private data class FavoritePopup(
    val current: String,
    val note: String,
    val submit: String,
    val names: Map<String, String>,
    val hidden: Map<String, String>,
)
