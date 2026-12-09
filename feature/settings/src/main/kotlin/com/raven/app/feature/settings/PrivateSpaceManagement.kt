package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.launch

@Composable
internal fun PrivateSpaceManagement(
    preferencesRepository: PreferencesRepository,
    shelfRepository: ShelfRepository,
    siteRegistry: SiteRegistry,
    onMessage: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val settings by preferencesRepository.settings.collectAsStateWithLifecycle(initialValue = null)
    val shelves by remember(shelfRepository) { shelfRepository.observeShelves() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val hiddenSites = settings?.hiddenSiteIds.orEmpty()
    val sites = remember(siteRegistry) { siteRegistry.allDescriptors().filterNot { it.id.isLocal } }
    val customShelves = remember(shelves) { shelves.filterNot { it.isSystem } }

    if (customShelves.isNotEmpty()) {
        RavenGroupedSection(title = "隐藏片单") {
            customShelves.forEachIndexed { index, shelf ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedSwitchRow(
                    title = shelf.name,
                    checked = shelf.isHidden,
                    onCheckedChange = { hidden ->
                        scope.launch {
                            runCatching { shelfRepository.setShelfHidden(shelf.id, hidden) }
                                .onFailure { onMessage("更新片单隐藏状态失败，请重试") }
                        }
                    },
                )
            }
        }
    }
    if (sites.isNotEmpty()) {
        RavenGroupedSection(title = "隐藏站点") {
            sites.forEachIndexed { index, site ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedSwitchRow(
                    title = site.displayName,
                    checked = site.id in hiddenSites,
                    onCheckedChange = { hidden ->
                        scope.launch {
                            runCatching { preferencesRepository.sites.setSiteHidden(site.id, hidden) }
                                .onFailure { onMessage("更新站点隐藏状态失败，请重试") }
                        }
                    },
                )
            }
        }
    }
}
