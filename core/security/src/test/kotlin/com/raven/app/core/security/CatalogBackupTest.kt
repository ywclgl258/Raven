package com.raven.app.core.security

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteCatalog
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteStatus
import org.junit.Assert.assertThrows
import org.junit.Test

class CatalogBackupTest {
    @Test fun archivedRuleSitesStillValidateTheirOwnLinksOnly() {
        val archived = SiteId("newphoto")
        val site = object : SitePlugin {
            override val descriptor = SiteDescriptor(archived, "Photo", primaryKind = MediaKind.PHOTO, defaultHost = "photo.example")
        }
        val sites = SiteRegistry(emptyList())
        sites.install(SiteCatalog(listOf(site), mapOf(archived to SiteStatus.RETIRED)))
        val validation = BackupValidationContext(sites)
        validation.validateSite(archived)
        validation.validateSiteUrl("https://photo.example/1.html", archived)
        assertThrows(BackupValidationException::class.java) {
            validation.validateSiteUrl("https://other.example/1.html", archived)
        }
    }
}
