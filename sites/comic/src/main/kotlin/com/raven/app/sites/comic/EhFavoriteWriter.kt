package com.raven.app.sites.comic

import com.raven.app.core.model.MediaKind
import com.raven.app.core.sitespi.AccountChoice
import com.raven.app.core.sitespi.AccountField
import com.raven.app.core.sitespi.AccountMutation
import com.raven.app.core.sitespi.AccountSnapshot
import com.raven.app.core.sitespi.AccountWriter
import org.jsoup.Jsoup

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
        val doc = Jsoup.parse(get(path).bodyText(), origin + path)
        val form = doc.select("form:has(textarea[name=favnote])").singleOrNull() ?: invalid()
        if (form.attr("action").isNotBlank() && form.absUrl("action") != origin + path) invalid()
        val note = form.select("textarea[name=favnote]").singleOrNull()?.wholeText() ?: invalid()
        val controls = form.select("input[name=favcat][type=radio]")
        val groups = controls.filter { it.attr("value").singleOrNull() in '0'..'9' && !it.hasAttr("disabled") }
        val saved = controls.any { it.attr("value") == "favdel" }
        val submit = form.select("input[name=submit]").singleOrNull()?.attr("value") ?: invalid()
        if (submit != (if (saved) "Apply Changes" else "Add to Favorites")) invalid()
        val current = if (saved) groups.singleOrNull { it.hasAttr("checked") }?.attr("value") ?: invalid() else "favdel"
        val names = groups.associate { radio ->
            val label = radio.closest("label")?.text()?.trim().orEmpty()
            val value = radio.attr("value")
            value to label.ifBlank { "分组 ${value.toInt() + 1}" }
        }
        if (names.isEmpty() || names.size != groups.size) invalid()
        val hidden = form.select("input[type=hidden][name]").filter {
            it.attr("name") in setOf("csrf_token", "token", "formkey")
        }.associate { it.attr("name") to it.attr("value") }
        val headers = mapOf("Origin" to origin, "Referer" to origin + path)
        fun choice(target: String, label: String): AccountChoice {
            val fields = hidden + mapOf("favcat" to target, "favnote" to note, "submit" to submit, "update" to "1")
            return AccountChoice(target, label, AccountMutation(path, headers = headers, form = fields))
        }
        val choices = buildList {
            names.forEach { (key, name) -> add(choice(key, if (saved) "移至「$name」" else "收藏到「$name」")) }
            if (saved) add(choice("favdel", "移出原站收藏"))
        }
        val status = names[current]?.let { "已收藏在「$it」" } ?: "未收藏"
        AccountSnapshot("${cookies["ipb_member_id"]}:${item.id}:$token", listOf(AccountField("group", current, status, choices)))
    }
}
