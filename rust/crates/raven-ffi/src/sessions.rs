//! Identity stays at the host HTTP boundary. Guests receive neither vault records nor request cookies.
use crate::{navigation::login_policy, CoreFfiError, RavenCoreEngine};
use raven_crypto::{open_utf8, OsVaultCipher};
use raven_db::{RavenDb, SettingValue};
use raven_plugin_host::{PageSession, PageSessionSource, TransportError};
use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, RwLock};
use url::Url;

#[derive(uniffi::Record)]
pub struct FfiPageAccount {
    pub epoch: i64,
    pub cookies: HashMap<String, String>,
    pub token: Option<String>,
}

#[uniffi::export(callback_interface)]
pub trait FfiAccountPort: Send + Sync {
    fn account_for_page(
        &self,
        site_id: String,
        page_url: String,
        api: bool,
    ) -> Result<FfiPageAccount, CoreFfiError>;
}

pub(crate) type Vault = Arc<RwLock<Option<Arc<dyn OsVaultCipher>>>>;

pub(crate) struct PageAccounts {
    db: Arc<RavenDb>,
    vault: Vault,
    port: RwLock<Option<Arc<dyn FfiAccountPort>>>,
    desktop_epoch: AtomicI64,
}

fn unavailable() -> TransportError {
    TransportError::Network("Site session unavailable".into())
}

impl PageAccounts {
    pub(crate) fn new(db: Arc<RavenDb>, vault: Vault) -> Self {
        Self {
            db,
            vault,
            port: RwLock::new(None),
            desktop_epoch: AtomicI64::new(0),
        }
    }

    fn read(
        &self,
        site: &str,
        url: &Url,
        api: bool,
    ) -> Result<Option<FfiPageAccount>, TransportError> {
        let port = self.port.read().map_err(|_| unavailable())?.clone();
        if let Some(port) = port {
            return port
                .account_for_page(site.to_string(), url.to_string(), api)
                .map(Some)
                .map_err(|_| unavailable());
        }
        if api {
            // Windows WebView2 stores browser cookies only.
            return Ok(None);
        }
        let epoch = self.desktop_epoch.load(Ordering::Acquire);
        if epoch & 1 == 0 {
            return Ok(None);
        }
        let key = format!("session_vault_{site}");
        let Some(SettingValue::String(sealed)) =
            self.db.setting_get(&key).map_err(|_| unavailable())?
        else {
            return Ok(None);
        };
        let cipher = self
            .vault
            .read()
            .map_err(|_| unavailable())?
            .clone()
            .ok_or_else(unavailable)?;
        let plain = open_utf8(
            cipher.as_ref(),
            &sealed,
            &format!("raven_session_vault_v1:{site}"),
        )
        .map_err(|_| unavailable())?;
        let cookies = serde_json::from_str(&plain).map_err(|_| unavailable())?;
        if self.desktop_epoch.load(Ordering::Acquire) != epoch {
            return Err(unavailable());
        }
        Ok(Some(FfiPageAccount {
            epoch,
            cookies,
            token: None,
        }))
    }
}

// These are read endpoints, not the plugin's general HTTP allowlist. In particular,
// copy2000.online is a public novel mirror outside the account service's trusted origins.
fn api_scheme(site: &str, url: &Url) -> Option<&'static str> {
    let segment = |s: &str| {
        !s.is_empty()
            && s.bytes()
                .all(|c| c.is_ascii_alphanumeric() || matches!(c, b'-' | b'_'))
    };
    let parts = url.path_segments()?.collect::<Vec<_>>();
    match (site, url.host_str()?, parts.as_slice()) {
        ("asmr100", "api.asmr-200.com" | "api.asmr-300.com" | "api.asmr.one", path) => match path {
            ["api", "works"] => Some("Bearer"),
            ["api", "work" | "tracks", id]
                if !id.is_empty() && id.bytes().all(|ch| ch.is_ascii_digit()) =>
            {
                Some("Bearer")
            }
            _ => None,
        },
        ("iwara", "api.iwara.tv", path) => match path {
            ["videos" | "search"] | ["subscriptions" | "favorites", "videos"] => Some("Bearer"),
            ["video", id] | ["video", id, "related" | "comments"] if segment(id) => Some("Bearer"),
            _ => None,
        },
        ("mangacopy", "api.copy202601.com", ["api", "v3", path @ ..]) => match path {
            ["ranks" | "recs" | "comics"] | ["search", "comic"] => Some("Token"),
            ["comic2", id] | ["comic", id, "group", "default", "chapters"] if segment(id) => {
                Some("Token")
            }
            ["comic", id, "chapter2", chapter] if segment(id) && segment(chapter) => Some("Token"),
            _ => None,
        },
        _ => None,
    }
}

impl PageSessionSource for PageAccounts {
    fn page_session(
        &self,
        site: &str,
        url: &Url,
        api: bool,
    ) -> Result<Option<PageSession>, TransportError> {
        if url.scheme() != "https"
            || url.port().is_some()
            || url.fragment().is_some()
            || !url.username().is_empty()
            || url.password().is_some()
        {
            return Ok(None);
        }
        let policy = if api {
            None
        } else {
            let Some(policy) = login_policy(site.to_owned()) else {
                return Ok(None);
            };
            let target = Url::parse(&policy.target_url).map_err(|_| unavailable())?;
            if url.origin() != target.origin() {
                return Ok(None);
            }
            Some(policy)
        };
        let scheme = if api { api_scheme(site, url) } else { None };
        if policy.is_none() && scheme.is_none() {
            return Ok(None);
        }
        if self.db.is_restoring().map_err(|_| unavailable())?
            || self
                .db
                .privacy_settings()
                .map_err(|_| unavailable())?
                .hidden_site_ids
                .contains(site)
        {
            return Err(unavailable());
        }
        let Some(account) = self.read(site, url, api)? else {
            return Ok(None);
        };
        if let Some(scheme) = scheme {
            let header_value = match account.token {
                Some(value)
                    if !value.is_empty()
                        && value.len() <= 8192
                        && value.bytes().all(|ch| ch.is_ascii_graphic()) =>
                {
                    format!("{scheme} {value}")
                }
                None => String::new(),
                _ => return Err(unavailable()),
            };
            return Ok(Some(PageSession {
                generation: account.epoch,
                header_value,
            }));
        }
        let policy = policy.ok_or_else(unavailable)?;
        let mut pairs = Vec::new();
        for name in policy
            .required_cookies
            .iter()
            .chain(&policy.optional_cookies)
        {
            if let Some(value) = account.cookies.get(name) {
                if value.is_empty()
                    || value.len() > 4096
                    || !value.bytes().all(|ch| ch.is_ascii_graphic() && ch != b';')
                {
                    return Err(unavailable());
                }
                pairs.push(format!("{name}={value}"));
            }
        }
        // A partial identity must never be presented as a complete account.
        let present = |name: &str| account.cookies.contains_key(name);
        let valid = if policy
            .required_cookies
            .iter()
            .any(|name| name == "hanime1_session")
        {
            present("hanime1_session") || present("laravel_session") || present("PHPSESSID")
        } else {
            policy.required_cookies.iter().all(|name| present(name))
        };
        let cookie = if valid {
            pairs.join("; ")
        } else {
            String::new()
        };
        Ok(Some(PageSession {
            generation: account.epoch,
            header_value: cookie,
        }))
    }
}

#[uniffi::export]
impl RavenCoreEngine {
    pub fn set_account_port(&self, port: Box<dyn FfiAccountPort>) -> Result<(), CoreFfiError> {
        let mut slot = self
            .accounts
            .port
            .write()
            .map_err(|_| CoreFfiError::Internal {
                detail: "Account provider unavailable".into(),
            })?;
        *slot = Some(Arc::from(port));
        Ok(())
    }

    /// Even epochs are locked. Relocking invalidates responses even if the same account is reopened.
    pub fn set_desktop_unlocked(&self, enabled: bool) {
        let _ =
            self.accounts
                .desktop_epoch
                .try_update(Ordering::AcqRel, Ordering::Acquire, |old| {
                    ((old & 1 != 0) != enabled).then(|| old.wrapping_add(1))
                });
    }

    pub fn desktop_session_epoch(&self) -> i64 {
        self.accounts.desktop_epoch.load(Ordering::Acquire)
    }

    pub fn desktop_account_changed(&self) {
        self.accounts.desktop_epoch.fetch_add(2, Ordering::AcqRel);
    }
}
