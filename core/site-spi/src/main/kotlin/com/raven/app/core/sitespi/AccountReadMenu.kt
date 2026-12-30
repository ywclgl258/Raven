package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.accountSection
import java.net.URI
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** The APK grants access to one existing read operation and its filter, never to arbitrary URLs. */
@Serializable
data class AccountReadSpec(
    val sourceSection: String,
    val listQuery: AccountFilterSlot,
    val folderQuery: AccountFilterSlot? = null,
    val defaults: AccountReadMenu,
)

@Serializable
data class AccountFilterSlot(val path: String, val parameter: String)

@Serializable
data class AccountReadMenu(val lists: List<AccountListFilter>, val folderFilter: String? = null)

@Serializable
data class AccountListFilter(val id: String, val title: String, val kind: SiteAccountList, val filter: String?)

private fun String.isFilterToken() = length in 1..64 && all {
    it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_'
}

/** Scoped to the current account read, including built-in mirror retries. No global URL overrides. */
internal class AccountQueryFilter(
    val site: SiteId,
    private val slot: AccountFilterSlot,
    private val value: String?,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AccountQueryFilter>

    init {
        require(value == null || value.isFilterToken())
    }

    fun applyTo(url: String): String {
        val uri = URI(url)
        require(uri.scheme == "https" && uri.rawPath == slot.path && uri.rawFragment == null)
        val fields = requireNotNull(uri.rawQuery).split('&')
        val original = fields.single { it.substringBefore('=') == slot.parameter }
        val query = fields.mapNotNull { field ->
            if (field != original) field else value?.let { "${slot.parameter}=$it" }
        }.joinToString("&")
        return url.substringBefore('?') + if (query.isEmpty()) "" else "?$query"
    }
}

/** Keep the pinned parser, auth checks and folder ID isolation when a menu changes. */
class AccountReadPlugin(
    private val base: SitePlugin,
    override val accountReads: AccountReadSpec,
    menu: AccountReadMenu = accountReads.defaults,
) : SitePlugin by base {
    fun withMenu(menu: AccountReadMenu) = AccountReadPlugin(base, accountReads, menu)

    companion object {
        /** The menu runs in the APK. Check the loaded site implementation without exposing its private endpoints. */
        val SitePlugin.baseClassLoader: ClassLoader?
            get() = (if (this is AccountReadPlugin) base else this).javaClass.classLoader
    }

    private val source = base.descriptor.sections.single {
        it.id == accountReads.sourceSection && it.requiresAuth && it.accountList != null && !it.isDirectory
    }
    private val lists = menu.lists.associateBy { it.id }
    private val filters = lists.mapValues { (_, item) -> AccountQueryFilter(id, accountReads.listQuery, item.filter) }

    override val descriptor = base.descriptor.run {
        val managed = accountReads.defaults.lists.map { it.id }.toSet()
        val reserved = sections.filterNot { it.requiresAuth && it.accountList != null && it.id in managed }
        require(lists.size in 1..64 && lists.size == menu.lists.size)
        val entries = menu.lists.map { item ->
            require(item.id.isFilterToken() && item.id != AccountFolders.SECTION && reserved.none { it.id == item.id })
            require(item.title.isNotBlank() && item.title.length <= 80 && item.title.none(Char::isISOControl))
            accountSection(item.id, item.title, item.kind, source.mediaKind)
        }
        copy(sections = reserved + entries)
    }
    override val feedSource = requireNotNull(base.feedSource).withAccountLists(
        descriptor.copy(sections = descriptor.sections.filter { it.id in lists }),
    ) { section, request ->
        withContext(filters.getValue(section.id)) {
            requireNotNull(base.feedSource).loadFeed(request.copy(section = source.id))
        }
    }
    override val accountFolders = (menu.folderFilter ?: accountReads.defaults.folderFilter)?.let { value ->
        requireNotNull(base.accountFolders).filteredIndex(
            AccountQueryFilter(id, requireNotNull(accountReads.folderQuery), value),
        )
    } ?: base.accountFolders
}
