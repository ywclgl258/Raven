use crate::privacy_settings::is_privacy_key;
use raven_model::CoreError;
use rusqlite::{params, Connection, OptionalExtension};

use crate::events::DbTable;
use crate::{now_epoch_ms, PrivacySettings, RavenDb};

pub const KEY_MIGRATED_FROM_DATASTORE_V1: &str = "migrated_from_datastore_v1";
const STARTUP_KEYS: &[&str] = &[
    "browse.default_site_id",
    "default_site_id",
    "startup_default_site_id",
];
const ACTIVE_KEY: &str = "browse.active_site_id";

pub struct BrowseSettings {
    pub startup: String,
    pub last: String,
    pub privacy: PrivacySettings,
}

#[derive(Clone, Debug, PartialEq)]
pub enum SettingValue {
    Bool(bool),
    I64(i64),
    F64(f64),
    String(String),
    StringSet(Vec<String>),
}

impl SettingValue {
    pub(crate) fn encode(&self) -> Result<(&'static str, String), CoreError> {
        match self {
            SettingValue::Bool(v) => Ok(("bool", if *v { "true" } else { "false" }.to_string())),
            SettingValue::I64(v) => Ok(("i64", v.to_string())),
            SettingValue::F64(v) => {
                if !v.is_finite() {
                    return Err(CoreError::Database(
                        "Cannot persist non-finite f64 setting value".to_string(),
                    ));
                }
                Ok(("f64", v.to_string()))
            }
            SettingValue::String(v) => Ok(("string", v.clone())),
            SettingValue::StringSet(v) => {
                let json = serde_json::to_string(v).map_err(|e| {
                    CoreError::Database(format!("Failed to serialize string_set setting: {e}"))
                })?;
                Ok(("string_set", json))
            }
        }
    }

    pub(crate) fn decode(value_type: &str, value_text: &str) -> Result<Self, CoreError> {
        match value_type {
            "bool" => match value_text {
                "true" => Ok(SettingValue::Bool(true)),
                "false" => Ok(SettingValue::Bool(false)),
                other => Err(CoreError::Database(format!(
                    "Invalid bool setting value: {other}"
                ))),
            },
            "i64" => value_text
                .parse::<i64>()
                .map(SettingValue::I64)
                .map_err(|e| CoreError::Database(format!("Invalid i64 setting value: {e}"))),
            "f64" => {
                let parsed = value_text
                    .parse::<f64>()
                    .map_err(|e| CoreError::Database(format!("Invalid f64 setting value: {e}")))?;
                if !parsed.is_finite() {
                    return Err(CoreError::Database(
                        "Persisted f64 setting value is not finite".to_string(),
                    ));
                }
                Ok(SettingValue::F64(parsed))
            }
            "string" => Ok(SettingValue::String(value_text.to_string())),
            "string_set" => serde_json::from_str::<Vec<String>>(value_text)
                .map(SettingValue::StringSet)
                .map_err(|e| CoreError::Database(format!("Invalid string_set setting JSON: {e}"))),
            other => Err(CoreError::Database(format!(
                "Unknown setting value_type: {other}"
            ))),
        }
    }
}

pub(crate) fn write_setting(
    conn: &Connection,
    key: &str,
    value: Option<&SettingValue>,
) -> Result<bool, CoreError> {
    let Some(value) = value else {
        return conn
            .execute("DELETE FROM app_settings WHERE key = ?1", params![key])
            .map(|count| count > 0)
            .map_err(|e| CoreError::Database(format!("Failed to delete app_settings: {e}")));
    };
    let (value_type, value_text) = value.encode()?;
    conn.execute(
        "INSERT INTO app_settings (key, value_type, value_text, updated_at)
         VALUES (?1, ?2, ?3, ?4)
         ON CONFLICT(key) DO UPDATE SET
           value_type = excluded.value_type,
           value_text = excluded.value_text,
           updated_at = excluded.updated_at",
        params![key, value_type, value_text, now_epoch_ms()],
    )
    .map(|count| count > 0)
    .map_err(|e| CoreError::Database(format!("Failed to write app_settings: {e}")))
}

impl RavenDb {
    fn change_setting(&self, key: &str, value: Option<&SettingValue>) -> Result<bool, CoreError> {
        if is_privacy_key(key) {
            return self.put_privacy_setting(key, value);
        }
        let conn = self.lock_conn()?;
        let changed = write_setting(&conn, key, value)?;
        if changed {
            self.emit_invalidation(vec![DbTable::AppSettings]);
        }
        Ok(changed)
    }

    pub fn setting_put(&self, key: &str, value: &SettingValue) -> Result<(), CoreError> {
        self.change_setting(key, Some(value)).map(|_| ())
    }

    fn read_setting(conn: &Connection, key: &str) -> Result<Option<SettingValue>, CoreError> {
        let row: Option<(String, String)> = conn
            .query_row(
                "SELECT value_type, value_text FROM app_settings WHERE key = ?1",
                params![key],
                |row| Ok((row.get(0)?, row.get(1)?)),
            )
            .optional()
            .map_err(|e| CoreError::Database(format!("Failed to read app_settings: {e}")))?;

        match row {
            Some((value_type, value_text)) => {
                Ok(Some(SettingValue::decode(&value_type, &value_text)?))
            }
            None => Ok(None),
        }
    }

    fn first_setting(conn: &Connection, keys: &[&str]) -> Result<Option<SettingValue>, CoreError> {
        for key in keys {
            if let Some(value) = Self::read_setting(conn, key)? {
                return Ok(Some(value));
            }
        }
        Ok(None)
    }

    pub fn setting_get(&self, key: &str) -> Result<Option<SettingValue>, CoreError> {
        let conn = self.lock_conn()?;
        if key == STARTUP_KEYS[0] {
            return Self::first_setting(&conn, STARTUP_KEYS);
        }
        Self::read_setting(&conn, key)
    }

    pub fn browse_settings(&self) -> Result<BrowseSettings, CoreError> {
        let conn = self.lock_conn()?;
        let text = |keys: &[&str]| {
            match Self::first_setting(&conn, keys)? {
                // An explicitly cleared default must not resurrect an imported preference.
                Some(SettingValue::String(value)) => Ok(value.trim().to_owned()),
                Some(_) => Err(CoreError::Database(format!(
                    "Invalid site setting: {}",
                    keys[0]
                ))),
                None => Ok(String::new()),
            }
        };
        Ok(BrowseSettings {
            startup: text(STARTUP_KEYS)?,
            last: text(&[ACTIVE_KEY, "active_site_id"])?,
            privacy: self.effective_privacy(&conn)?,
        })
    }

    /// Decide under the same database lock as the write. A private switch stays in UI memory.
    pub fn remember_browse_site(&self, id: &str) -> Result<(), CoreError> {
        let conn = self.lock_conn()?;
        let privacy = self.effective_privacy(&conn)?;
        if !privacy.hidden_site_ids.contains(id)
            && !privacy.global_incognito
            && !privacy.site_incognito_ids.contains(id)
        {
            let value = SettingValue::String(id.to_owned());
            if Self::read_setting(&conn, ACTIVE_KEY)?.as_ref() != Some(&value) {
                write_setting(&conn, ACTIVE_KEY, Some(&value))?;
                self.emit_invalidation(vec![DbTable::AppSettings]);
            }
        }
        Ok(())
    }

    pub fn setting_delete(&self, key: &str) -> Result<bool, CoreError> {
        self.change_setting(key, None)
    }

    pub fn is_datastore_v1_migrated(&self) -> Result<bool, CoreError> {
        Ok(matches!(
            self.setting_get(KEY_MIGRATED_FROM_DATASTORE_V1)?,
            Some(SettingValue::Bool(true))
        ))
    }

    pub fn mark_datastore_v1_migrated(&self) -> Result<(), CoreError> {
        self.setting_put(KEY_MIGRATED_FROM_DATASTORE_V1, &SettingValue::Bool(true))
    }
}
