use std::collections::HashMap;

use crate::{CoreFfiError, FfiPluginSummary, RavenCoreEngine};

pub(crate) const LIVE_SITES: &[(&str, &str)] = include!(concat!(env!("OUT_DIR"), "/live_sites.rs"));

#[derive(uniffi::Enum, Debug, Clone, Copy, PartialEq, Eq)]
pub enum FfiSiteAuth {
    Unavailable,
    LoadPlugin,
    NoLogin,
    WebView,
    CookieImport,
    Credentials,
    Jwt,
}

#[derive(uniffi::Record)]
pub struct FfiBrowserLogin {
    pub site_id: String,
    pub login_url: String,
    pub target_url: String,
    pub allowed_hosts: Vec<String>,
    pub required_cookies: Vec<String>,
    pub optional_cookies: Vec<String>,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct FfiBrowseSite {
    pub plugin: FfiPluginSummary,
    pub incognito: bool,
}

#[derive(uniffi::Record, Debug)]
pub struct FfiBrowseNavigation {
    pub sites: Vec<FfiBrowseSite>,
    pub selected: Option<String>,
}

#[uniffi::export]
impl RavenCoreEngine {
    pub fn set_platform_privacy(
        &self,
        global: bool,
        private_sites: Vec<String>,
        hidden_sites: Vec<String>,
    ) -> Result<(), CoreFfiError> {
        self.db
            .set_platform_privacy(global, private_sites, hidden_sites)?;
        Ok(())
    }

    pub fn browse_navigation(
        &self,
        catalog: Option<Vec<FfiPluginSummary>>,
        current: Option<String>,
    ) -> Result<FfiBrowseNavigation, CoreFfiError> {
        let settings = self.db.browse_settings()?;
        let privacy = settings.privacy;
        let incognito =
            |id: &str| privacy.global_incognito || privacy.site_incognito_ids.contains(id);
        let mut loaded: HashMap<_, _> = self
            .list_plugins()
            .into_iter()
            .map(|plugin| (plugin.id.clone(), plugin))
            .collect();
        let mut available = HashMap::new();
        if let Some(catalog) = catalog {
            for site in catalog {
                if available.insert(site.id.clone(), site).is_some() {
                    return Err(CoreFfiError::InvalidInput {
                        detail: "Duplicate browse site".into(),
                    });
                }
            }
        } else {
            available = std::mem::take(&mut loaded);
        }
        // An already loaded component can enrich an available tab, never add an unlisted one.
        let registry = LIVE_SITES.iter().filter_map(|&(id, kind)| {
            let summary = available.get_mut(id)?;
            if summary.primary_kind != kind {
                return None;
            }
            if let Some(plugin) = loaded.remove(id) {
                if plugin.primary_kind != kind {
                    return None;
                }
                *summary = plugin;
            }
            Some(id)
        });
        let plan = raven_navigation::plan(
            registry,
            |id| privacy.hidden_site_ids.contains(id),
            incognito,
            &settings.startup,
            &settings.last,
            current.as_deref(),
        );
        let sites = plan
            .visible
            .into_iter()
            .map(|id| FfiBrowseSite {
                plugin: available[id].clone(),
                incognito: incognito(id),
            })
            .collect();
        Ok(FfiBrowseNavigation {
            sites,
            selected: plan.selected.map(str::to_owned),
        })
    }

    /// Ask the verified guest only on an explicit request. Never accept a host-selected
    /// login URL or expose credentials when deciding which platform control is applicable.
    pub fn site_auth(&self, site_id: String) -> Result<FfiSiteAuth, CoreFfiError> {
        use raven_plugin_host::AuthMode;

        let Some(&(_, kind)) = LIVE_SITES.iter().find(|&&(site, _)| site == site_id) else {
            return Ok(FfiSiteAuth::Unavailable);
        };
        if self.db.is_restoring()?
            || self
                .db
                .privacy_settings()?
                .hidden_site_ids
                .contains(&site_id)
        {
            return Ok(FfiSiteAuth::Unavailable);
        }
        if !self.plugin_host.loaded_as(&site_id, kind)? {
            return Ok(FfiSiteAuth::LoadPlugin);
        }
        let mode = self.plugin_host.call_get_auth_mode(&site_id)?;
        self.require_browse_site(&site_id)?;
        if self.db.is_restoring()? {
            return Ok(FfiSiteAuth::Unavailable);
        }
        Ok(match mode {
            AuthMode::None => FfiSiteAuth::NoLogin,
            AuthMode::WebviewCookie => FfiSiteAuth::WebView,
            AuthMode::CookieImport => FfiSiteAuth::CookieImport,
            AuthMode::Credentials => FfiSiteAuth::Credentials,
            AuthMode::Jwt => FfiSiteAuth::Jwt,
        })
    }

    /// A guest can advertise a login mode, but cannot select the browser's origin or cookie scope.
    pub fn browser_login(&self, site_id: String) -> Result<Option<FfiBrowserLogin>, CoreFfiError> {
        if self.site_auth(site_id.clone())? != FfiSiteAuth::WebView {
            return Ok(None);
        }
        Ok(login_policy(site_id))
    }

    pub fn remember_browse_site(&self, site_id: String) -> Result<(), CoreFfiError> {
        self.require_browse_site(&site_id)?;
        self.db.remember_browse_site(&site_id)?;
        Ok(())
    }
}

impl RavenCoreEngine {
    pub(crate) fn require_browse_site(&self, id: &str) -> Result<(), CoreFfiError> {
        if let Some(&(_, kind)) = LIVE_SITES.iter().find(|&&(site, _)| site == id) {
            if self.plugin_host.loaded_as(id, kind)?
                && !self.db.privacy_settings()?.hidden_site_ids.contains(id)
            {
                return Ok(());
            }
        }
        Err(CoreFfiError::PluginNotFound {
            site_id: id.to_owned(),
        })
    }
}

pub(crate) fn login_policy(site_id: String) -> Option<FfiBrowserLogin> {
    let strings = |values: &[&str]| values.iter().map(|v| v.to_string()).collect::<Vec<_>>();
    let policy = match site_id.as_str() {
        "ehentai" | "exhentai" => FfiBrowserLogin {
            target_url: if site_id == "exhentai" {
                "https://exhentai.org/".into()
            } else {
                "https://e-hentai.org/".into()
            },
            site_id,
            login_url: "https://forums.e-hentai.org/index.php?act=Login".into(),
            allowed_hosts: strings(&[
                "forums.e-hentai.org",
                "e-hentai.org",
                "exhentai.org",
                "www.e-hentai.org",
                "www.exhentai.org",
                "challenges.cloudflare.com",
            ]),
            required_cookies: strings(&["ipb_member_id", "ipb_pass_hash"]),
            optional_cookies: strings(&["igneous", "sk"]),
        },
        "hanime1" => FfiBrowserLogin {
            site_id,
            login_url: "https://hanime1.me/login".into(),
            target_url: "https://hanime1.me/".into(),
            allowed_hosts: strings(&["hanime1.me", "www.hanime1.me", "challenges.cloudflare.com"]),
            required_cookies: strings(&["hanime1_session"]),
            // Challenge cookies are never stored in an account record.
            optional_cookies: strings(&["laravel_session", "PHPSESSID", "XSRF-TOKEN"]),
        },
        _ => return None,
    };
    Some(policy)
}

#[cfg(test)]
mod tests {
    use super::*;
    use raven_db::SettingValue;

    fn descriptor(id: &str, kind: &str) -> FfiPluginSummary {
        FfiPluginSummary {
            id: id.into(),
            primary_kind: kind.into(),
            name: id.into(),
            version: "1".into(),
        }
    }

    #[test]
    fn lazy_catalog_cannot_introduce_frozen_sites_wrong_groups_or_duplicates() {
        let engine = RavenCoreEngine::open(":memory:".into()).unwrap();
        let site = descriptor("jmcomic", "COMIC");
        let catalog = vec![
            descriptor("coserslove", "PHOTO"),
            descriptor("cospie", "VIDEO"),
            descriptor("hanime1", "NOVEL"),
            descriptor("unknown", "PHOTO"),
            site.clone(),
        ];
        let plan = engine
            .browse_navigation(Some(catalog), Some("cospie".into()))
            .unwrap();
        assert_eq!(plan.selected.as_deref(), Some("jmcomic"));
        assert_eq!(plan.sites.len(), 1);
        assert!(engine
            .browse_navigation(Some(vec![site.clone(), site]), None)
            .is_err());
        assert!(engine.list_plugins().is_empty());
    }

    #[test]
    fn startup_and_last_used_have_separate_precedence_and_private_writes_emit_nothing() {
        let engine = RavenCoreEngine::open(":memory:".into()).unwrap();
        let db = &engine.db;
        let set = |key, value: &str| {
            db.setting_put(key, &SettingValue::String(value.into()))
                .unwrap()
        };
        set("active_site_id", "hitomi");
        set("startup_default_site_id", "jmcomic");
        assert_eq!(db.browse_settings().unwrap().startup, "jmcomic");
        set("default_site_id", "mangacopy");
        assert_eq!(db.browse_settings().unwrap().startup, "mangacopy");
        set("browse.default_site_id", "");
        db.remember_browse_site("hanime1").unwrap();
        db.set_site_incognito("jmcomic", true).unwrap();
        db.set_site_hidden("hitomi", true).unwrap();
        let mut events = db.subscribe();
        {
            let _scope = db.enter_restore_scope();
            for id in ["jmcomic", "hitomi", "hanime1"] {
                db.remember_browse_site(id).unwrap();
            }
        }
        assert!(matches!(
            events.try_recv(),
            Err(tokio::sync::broadcast::error::TryRecvError::Empty)
        ));
        let prefs = db.browse_settings().unwrap();
        assert!(prefs.startup.is_empty());
        assert_eq!(prefs.last, "hanime1");
        db.setting_put("browse.default_site_id", &SettingValue::Bool(false))
            .unwrap();
        assert!(db.browse_settings().is_err());
    }
}
