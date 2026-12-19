use std::sync::Arc;

use raven_db::RavenDb;
use raven_model::{CoreError, PluginSummary};
use raven_plugin_host::WasmPluginHost;

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreFfiError {
    #[error("Database error: {detail}")]
    Database { detail: String },
    #[error("Plugin error: {detail}")]
    Plugin { detail: String },
    #[error("Plugin not found: {site_id}")]
    PluginNotFound { site_id: String },
    #[error("Internal error: {detail}")]
    Internal { detail: String },
}

impl From<CoreError> for CoreFfiError {
    fn from(err: CoreError) -> Self {
        match err {
            CoreError::Database(detail) => Self::Database { detail },
            CoreError::Plugin(detail) => Self::Plugin { detail },
            CoreError::PluginNotFound(site_id) => Self::PluginNotFound { site_id },
            CoreError::Internal(detail) => Self::Internal { detail },
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiCoreHealth {
    pub core_version: String,
    pub sqlite_version: String,
    pub db_user_version: i32,
    pub loaded_plugin_count: u32,
    pub target_arch: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiPluginSummary {
    pub id: String,
    pub name: String,
    pub primary_kind: String,
    pub version: String,
}

impl From<PluginSummary> for FfiPluginSummary {
    fn from(summary: PluginSummary) -> Self {
        Self {
            id: summary.id,
            name: summary.name,
            primary_kind: summary.primary_kind,
            version: summary.version,
        }
    }
}

#[derive(uniffi::Object)]
pub struct RavenCoreEngine {
    db: Arc<RavenDb>,
    plugin_host: Arc<WasmPluginHost>,
}

#[uniffi::export]
impl RavenCoreEngine {
    #[uniffi::constructor]
    pub fn open(db_path: String) -> Result<Arc<Self>, CoreFfiError> {
        let db = Arc::new(RavenDb::open(&db_path)?);
        let plugin_host = Arc::new(WasmPluginHost::new()?);
        Ok(Arc::new(Self { db, plugin_host }))
    }

    pub fn health_check(&self) -> Result<FfiCoreHealth, CoreFfiError> {
        let status = self.db.status()?;
        let loaded_plugin_count = self.plugin_host.loaded_plugins().len() as u32;
        Ok(FfiCoreHealth {
            core_version: env!("CARGO_PKG_VERSION").to_string(),
            sqlite_version: status.sqlite_version,
            db_user_version: status.user_version,
            loaded_plugin_count,
            target_arch: std::env::consts::ARCH.to_string(),
        })
    }

    pub fn kv_put(&self, key: String, value: String) -> Result<(), CoreFfiError> {
        self.db.kv_put(&key, &value)?;
        Ok(())
    }

    pub fn kv_get(&self, key: String) -> Result<Option<String>, CoreFfiError> {
        Ok(self.db.kv_get(&key)?)
    }

    pub fn list_plugins(&self) -> Vec<FfiPluginSummary> {
        self.plugin_host
            .loaded_plugins()
            .into_iter()
            .map(FfiPluginSummary::from)
            .collect()
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl RavenCoreEngine {
    pub async fn load_wasm_plugin(
        &self,
        wasm_bytes: Vec<u8>,
    ) -> Result<FfiPluginSummary, CoreFfiError> {
        let host = Arc::clone(&self.plugin_host);
        let summary = tokio::task::spawn_blocking(move || host.load_component(&wasm_bytes))
            .await
            .map_err(|e| CoreFfiError::Internal {
                detail: format!("Plugin load task failed: {e}"),
            })??;
        Ok(FfiPluginSummary::from(summary))
    }

    pub async fn ping_plugin(&self, site_id: String, input: String) -> Result<String, CoreFfiError> {
        let host = Arc::clone(&self.plugin_host);
        let reply = tokio::task::spawn_blocking(move || host.ping(&site_id, &input))
            .await
            .map_err(|e| CoreFfiError::Internal {
                detail: format!("Plugin ping task failed: {e}"),
            })??;
        Ok(reply)
    }
}
