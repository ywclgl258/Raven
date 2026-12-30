use std::collections::BTreeSet;

use raven_model::CoreError;
use rusqlite::{Connection, TransactionBehavior};

use crate::{DbTable, IncognitoPolicy, PrivateLibraryAccess, RavenDb, SettingValue};

const GLOBAL: &str = "privacy.global_incognito";
const INCOGNITO: &str = "privacy.site_incognito_ids";
const SITES: &str = "privacy.hidden_site_ids";
const SHELVES: &str = "privacy.hidden_shelf_ids";

pub(crate) fn is_privacy_key(key: &str) -> bool {
    matches!(key, GLOBAL | INCOGNITO | SITES | SHELVES)
}

#[derive(Debug, Default, PartialEq, Eq)]
pub struct PrivacySettings {
    pub global_incognito: bool,
    pub site_incognito_ids: BTreeSet<String>,
    pub hidden_site_ids: BTreeSet<String>,
    pub hidden_shelf_ids: BTreeSet<String>,
}

fn invalid(key: &str) -> CoreError {
    CoreError::Database(format!("Invalid privacy setting: {key}"))
}

fn ids(key: &str, value: &SettingValue) -> Result<BTreeSet<String>, CoreError> {
    // Android imported JSON arrays, while the early desktop UI wrote comma-separated IDs.
    let entries = match value {
        SettingValue::StringSet(values) => values.clone(),
        SettingValue::String(raw) if raw.trim_start().starts_with('[') => {
            serde_json::from_str::<Vec<String>>(raw).map_err(|_| invalid(key))?
        }
        SettingValue::String(raw) => raw.split(',').map(str::to_owned).collect(),
        _ => return Err(invalid(key)),
    };
    Ok(if key == SHELVES {
        normalize_shelves(entries)
    } else {
        normalize_sites(entries)
    })
}

// SiteId.fromOrNull canonicalizes legacy IDs. User shelf IDs remain case sensitive.
pub(crate) fn normalize_sites(entries: impl IntoIterator<Item = String>) -> BTreeSet<String> {
    entries
        .into_iter()
        .map(|s| s.trim().to_lowercase())
        .filter(|s| !s.is_empty())
        .collect()
}

fn normalize_shelves(entries: impl IntoIterator<Item = String>) -> BTreeSet<String> {
    entries
        .into_iter()
        .map(|s| s.trim().to_owned())
        .filter(|s| !s.is_empty())
        .collect()
}

impl PrivacySettings {
    pub(crate) fn load(conn: &Connection) -> Result<Self, CoreError> {
        let mut result = Self::default();
        let sql = "SELECT key, value_type, value_text FROM app_settings WHERE key IN (?1,?2,?3,?4)";
        let read_error = |e| CoreError::Database(format!("Read privacy settings: {e}"));
        let mut stmt = conn.prepare(sql).map_err(read_error)?;
        let mut rows = stmt
            .query([GLOBAL, INCOGNITO, SITES, SHELVES])
            .map_err(read_error)?;
        while let Some(row) = rows.next().map_err(read_error)? {
            let key: String = row.get(0).map_err(read_error)?;
            let kind: String = row.get(1).map_err(read_error)?;
            let raw: String = row.get(2).map_err(read_error)?;
            let value = SettingValue::decode(&kind, &raw).map_err(|_| invalid(&key))?;
            result.assign(&key, Some(&value))?;
        }
        Ok(result)
    }

    fn assign(&mut self, key: &str, value: Option<&SettingValue>) -> Result<(), CoreError> {
        match key {
            GLOBAL => {
                self.global_incognito = match value {
                    Some(SettingValue::Bool(flag)) => *flag,
                    None => false,
                    _ => return Err(invalid(key)),
                }
            }
            _ => *self.ids_mut(key)? = value.map(|v| ids(key, v)).transpose()?.unwrap_or_default(),
        }
        Ok(())
    }

    fn ids_mut(&mut self, key: &str) -> Result<&mut BTreeSet<String>, CoreError> {
        match key {
            INCOGNITO => Ok(&mut self.site_incognito_ids),
            SITES => Ok(&mut self.hidden_site_ids),
            SHELVES => Ok(&mut self.hidden_shelf_ids),
            _ => Err(invalid(key)),
        }
    }

    fn restrict(&mut self, platform: &Self) {
        self.global_incognito |= platform.global_incognito;
        self.site_incognito_ids
            .extend(platform.site_incognito_ids.iter().cloned());
        self.hidden_site_ids
            .extend(platform.hidden_site_ids.iter().cloned());
    }

    pub(crate) fn apply(self, incognito: &mut IncognitoPolicy, privacy: &mut PrivateLibraryAccess) {
        *incognito = IncognitoPolicy::new();
        incognito.set_global(self.global_incognito);
        for id in self.site_incognito_ids {
            incognito.set_site(&id, true);
        }
        // Preserve a restore already in progress on this connection.
        privacy.set_hidden_sites(self.hidden_site_ids);
        privacy.set_hidden_shelves(self.hidden_shelf_ids);
    }
}

impl RavenDb {
    fn platform_policy(&self) -> Result<std::sync::MutexGuard<'_, PrivacySettings>, CoreError> {
        self.platform_privacy
            .lock()
            .map_err(|_| CoreError::Database("Platform privacy unavailable".into()))
    }

    pub(crate) fn effective_privacy(
        &self,
        conn: &Connection,
    ) -> Result<PrivacySettings, CoreError> {
        let mut state = PrivacySettings::load(conn)?;
        state.restrict(&*self.platform_policy()?);
        Ok(state)
    }

    pub fn privacy_settings(&self) -> Result<PrivacySettings, CoreError> {
        let conn = self.lock_conn()?;
        self.effective_privacy(&conn)
    }

    /// A device session may tighten privacy. Its restrictions never overwrite account preferences.
    /// Serialize changes with writers in the same order as update_privacy.
    pub fn set_platform_privacy(
        &self,
        global: bool,
        private: Vec<String>,
        hidden: Vec<String>,
    ) -> Result<(), CoreError> {
        let next = PrivacySettings {
            global_incognito: global,
            site_incognito_ids: normalize_sites(private),
            hidden_site_ids: normalize_sites(hidden),
            ..PrivacySettings::default()
        };
        let conn = self.lock_conn()?;
        let mut platform = self.platform_policy()?;
        if *platform == next {
            return Ok(());
        }
        let mut state = PrivacySettings::load(&conn)?;
        state.restrict(&next);
        let mut incognito = self.lock_incognito()?;
        let mut privacy = self.lock_privacy()?;
        *platform = next;
        state.apply(&mut incognito, &mut privacy);
        self.emit_invalidation(vec![DbTable::AppSettings, DbTable::LibrarySearchFts]);
        Ok(())
    }

    // All clients, including the legacy settings importer, update the same committed policy.
    fn update_privacy(
        &self,
        key: &str,
        change: impl FnOnce(
            &mut PrivacySettings,
            &Connection,
        ) -> Result<Option<SettingValue>, CoreError>,
    ) -> Result<bool, CoreError> {
        let mut conn = self.lock_conn()?;
        let tx = conn
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(|e| CoreError::Database(format!("Begin privacy update: {e}")))?;
        let mut state = PrivacySettings::load(&tx)?;
        let value = change(&mut state, &tx)?;
        state.restrict(&*self.platform_policy()?);
        let changed = crate::settings::write_setting(&tx, key, value.as_ref())?;
        let mut incognito = self.lock_incognito()?;
        let mut privacy = self.lock_privacy()?;
        tx.commit()
            .map_err(|e| CoreError::Database(format!("Commit privacy update: {e}")))?;
        state.apply(&mut incognito, &mut privacy);
        if changed {
            let mut tables = vec![DbTable::AppSettings];
            if matches!(key, SITES | SHELVES) {
                tables.push(DbTable::LibrarySearchFts);
            }
            self.emit_invalidation(tables);
        }
        Ok(changed)
    }

    pub(crate) fn put_privacy_setting(
        &self,
        key: &str,
        value: Option<&SettingValue>,
    ) -> Result<bool, CoreError> {
        self.update_privacy(key, |state, _| {
            state.assign(key, value)?;
            Ok(value.cloned())
        })
    }

    fn edit_ids(
        &self,
        key: &str,
        edit: impl FnOnce(&mut BTreeSet<String>),
    ) -> Result<(), CoreError> {
        self.update_privacy(key, |state, _| {
            let values = state.ids_mut(key)?;
            edit(values);
            let json = serde_json::to_string(values).map_err(|_| invalid(key))?;
            Ok(Some(SettingValue::String(json)))
        })?;
        Ok(())
    }

    fn toggle_id(&self, key: &str, id: &str, enabled: bool) -> Result<(), CoreError> {
        let id = id.trim();
        if id.is_empty() {
            return Err(invalid(key));
        }
        let id = if key == SHELVES {
            id.to_owned()
        } else {
            id.to_lowercase()
        };
        self.edit_ids(key, |values| {
            if enabled {
                values.insert(id);
            } else {
                values.remove(&id);
            }
        })
    }

    /// Use the same write transaction for the shortcut's read and toggle.
    pub fn toggle_global_incognito(&self) -> Result<bool, CoreError> {
        let mut enabled = false;
        self.update_privacy(GLOBAL, |state, _| {
            if self.platform_policy()?.global_incognito {
                return Err(CoreError::Database(
                    "Device session requires incognito".into(),
                ));
            }
            enabled = !state.global_incognito;
            state.global_incognito = enabled;
            Ok(Some(SettingValue::Bool(enabled)))
        })?;
        Ok(enabled)
    }

    pub fn set_global_incognito(&self, enabled: bool) -> Result<(), CoreError> {
        self.setting_put(GLOBAL, &SettingValue::Bool(enabled))
    }

    pub fn set_site_incognito(&self, site_id: &str, enabled: bool) -> Result<(), CoreError> {
        self.toggle_id(INCOGNITO, site_id, enabled)
    }

    pub fn set_site_hidden(&self, site_id: &str, hidden: bool) -> Result<(), CoreError> {
        self.toggle_id(SITES, site_id, hidden)
    }

    pub fn set_shelf_hidden(&self, shelf_id: &str, hidden: bool) -> Result<(), CoreError> {
        if hidden {
            return self.toggle_id(SHELVES, shelf_id, true);
        }
        let id = shelf_id.trim();
        if id.is_empty() {
            return Err(invalid(SHELVES));
        }
        let mut legacy = false;
        let changed = self.update_privacy(SHELVES, |state, tx| {
            legacy = tx
                .execute(
                    "UPDATE shelves SET is_hidden=0 WHERE id=?1 AND is_hidden=1",
                    [id],
                )
                .map_err(crate::collections::database)?
                > 0;
            state.hidden_shelf_ids.remove(id);
            let json =
                serde_json::to_string(&state.hidden_shelf_ids).map_err(|_| invalid(SHELVES))?;
            Ok(Some(SettingValue::String(json)))
        })?;
        if legacy && !changed {
            self.emit_invalidation(vec![DbTable::Shelves, DbTable::LibrarySearchFts]);
        }
        Ok(())
    }

    pub fn set_hidden_sites(
        &self,
        sites: impl IntoIterator<Item = String>,
    ) -> Result<(), CoreError> {
        self.edit_ids(SITES, |values| *values = normalize_sites(sites))
    }

    pub fn set_hidden_shelves(
        &self,
        shelves: impl IntoIterator<Item = String>,
    ) -> Result<(), CoreError> {
        self.edit_ids(SHELVES, |values| *values = normalize_shelves(shelves))
    }
}
