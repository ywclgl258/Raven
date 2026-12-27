package com.raven.app.core.sitespi

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.accountSection
import java.util.UUID

data class AccountFolder(val id: String, val title: String)
data class AccountFolderPage(val folders: List<AccountFolder>, val page: Int, val more: Boolean)

/** Keep original IDs and folder names out of navigation state and public channel metadata. */
class AccountFolders(
    private val site: SiteId,
    private val store: SiteSessionStore,
    title: String,
    media: MediaKind,
    private val index: suspend (page: Int, epoch: Long) -> AccountFolderPage,
    private val contents: suspend (id: String, request: FeedRequest, epoch: Long) -> FeedPage,
) {
    val section = accountSection(SECTION, title, SiteAccountList.PLAYLISTS, media)
    private val choices = LruCache<String, Pair<Long, String>>(maxEntries = 100)

    internal fun filteredIndex(filter: AccountQueryFilter) = AccountFolders(
        site, store, section.title, requireNotNull(section.mediaKind),
        index = { page, epoch -> kotlinx.coroutines.withContext(filter) { index(page, epoch) } },
        contents = contents,
    )

    suspend fun list(page: Int): AccountFolderPage = store.readAccount(site) { epoch ->
        if (page < 1) throw SiteException.ParseError("分组页码无效", site)
        val result = index(page, epoch)
        if (result.page != page || result.folders.size > 100 || result.folders.any { it.id.isBlank() || it.title.isBlank() }) {
            throw SiteException.ParseError("原站分组数据无效", site)
        }
        result.copy(folders = result.folders.distinctBy { it.id }.map { folder ->
            val key = UUID.randomUUID().toString()
            choices.put(key, epoch to folder.id)
            folder.copy(id = key)
        })
    }

    class SelectionExpired(site: SiteId) : SiteException.ParseError("请返回账号页重新选择分组", site)

    suspend fun load(request: FeedRequest): FeedPage = store.readAccount(site) { epoch ->
        if (request.siteId != site || request.section?.trim() != SECTION || request.page < 1) {
            throw SiteException.ParseError("分组请求无效", site)
        }
        val choice = request.category?.let(choices::get)
        if (choice == null || choice.first != epoch) throw SelectionExpired(site)
        contents(choice.second, request, epoch)
    }

    companion object {
        const val SECTION = "account-folder"
    }
}
