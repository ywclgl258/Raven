use thiserror::Error;

#[derive(Debug, Error)]
pub enum CoreError {
    #[error("Database error: {0}")]
    Database(String),
    #[error("Plugin error: {0}")]
    Plugin(String),
    #[error("Plugin not found: {0}")]
    PluginNotFound(String),
    #[error("Internal error: {0}")]
    Internal(String),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DbStatus {
    pub sqlite_version: String,
    pub user_version: i32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PluginSummary {
    pub id: String,
    pub name: String,
    pub primary_kind: String,
    pub version: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CoreHealth {
    pub core_version: String,
    pub sqlite_version: String,
    pub db_user_version: i32,
    pub loaded_plugin_count: u32,
    pub target_arch: String,
}
