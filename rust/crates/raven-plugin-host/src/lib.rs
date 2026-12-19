use std::collections::HashMap;
use std::sync::RwLock;

use raven_model::{CoreError, PluginSummary};
use sha2::{Digest, Sha256};
use url::Url;
use wasmtime::component::{bindgen, Component, Linker, ResourceTable};
use wasmtime::{Config, Engine, Store};
use wasmtime_wasi::{WasiCtx, WasiCtxView, WasiView};

bindgen!({
    path: "../../wit",
    world: "site-world",
});

struct HostState {
    wasi_ctx: WasiCtx,
    resource_table: ResourceTable,
}

impl Default for HostState {
    fn default() -> Self {
        Self {
            // Strictly zero-capability sandbox: no preopens, no env, no stdio, no network.
            wasi_ctx: WasiCtx::builder().build(),
            resource_table: ResourceTable::new(),
        }
    }
}

impl WasiView for HostState {
    fn ctx(&mut self) -> WasiCtxView<'_> {
        WasiCtxView {
            ctx: &mut self.wasi_ctx,
            table: &mut self.resource_table,
        }
    }
}

impl raven::plugin::host_kit::Host for HostState {
    fn normalize_url(&mut self, raw: String) -> String {
        let trimmed = raw.trim();
        match Url::parse(trimmed) {
            Ok(mut parsed) => {
                parsed.set_fragment(None);
                parsed.to_string()
            }
            Err(_) => trimmed.to_string(),
        }
    }

    fn sha256_hex(&mut self, input: String) -> String {
        let digest = Sha256::digest(input.as_bytes());
        hex::encode(digest)
    }
}

struct LoadedPlugin {
    summary: PluginSummary,
    component: Component,
}

pub struct WasmPluginHost {
    engine: Engine,
    linker: Linker<HostState>,
    plugins: RwLock<HashMap<String, LoadedPlugin>>,
}

impl WasmPluginHost {
    pub fn new() -> Result<Self, CoreError> {
        let mut config = Config::new();
        config.wasm_component_model(true);

        // Cranelift does not target 32-bit ARM; use Pulley bytecode interpreter there.
        #[cfg(target_pointer_width = "32")]
        config
            .target("pulley32")
            .map_err(|e| CoreError::Plugin(format!("Failed to configure pulley32 target: {e}")))?;

        let engine = Engine::new(&config)
            .map_err(|e| CoreError::Plugin(format!("Failed to create Wasmtime engine: {e}")))?;

        let mut linker = Linker::new(&engine);
        wasmtime_wasi::p2::add_to_linker_sync(&mut linker)
            .map_err(|e| CoreError::Plugin(format!("Failed to link WASI p2 runtime: {e}")))?;
        SiteWorld::add_to_linker::<_, wasmtime::component::HasSelf<_>>(&mut linker, |state| state)
            .map_err(|e| CoreError::Plugin(format!("Failed to link host-kit interface: {e}")))?;

        Ok(Self {
            engine,
            linker,
            plugins: RwLock::new(HashMap::new()),
        })
    }

    pub fn load_component(&self, wasm_bytes: &[u8]) -> Result<PluginSummary, CoreError> {
        let component = Component::new(&self.engine, wasm_bytes)
            .map_err(|e| CoreError::Plugin(format!("Failed to compile WASM component: {e}")))?;

        let mut store = Store::new(&self.engine, HostState::default());
        let instance = SiteWorld::instantiate(&mut store, &component, &self.linker)
            .map_err(|e| CoreError::Plugin(format!("Failed to instantiate WASM plugin: {e}")))?;

        let desc = instance
            .raven_plugin_site_plugin()
            .call_descriptor(&mut store)
            .map_err(|e| CoreError::Plugin(format!("Failed to read plugin descriptor: {e}")))?;

        let summary = PluginSummary {
            id: desc.id,
            name: desc.name,
            primary_kind: desc.primary_kind,
            version: desc.version,
        };

        let mut guard = self
            .plugins
            .write()
            .map_err(|_| CoreError::Internal("Plugin registry lock poisoned".to_string()))?;
        guard.insert(
            summary.id.clone(),
            LoadedPlugin {
                summary: summary.clone(),
                component,
            },
        );
        Ok(summary)
    }

    pub fn ping(&self, site_id: &str, input: &str) -> Result<String, CoreError> {
        let component = {
            let guard = self
                .plugins
                .read()
                .map_err(|_| CoreError::Internal("Plugin registry lock poisoned".to_string()))?;
            guard
                .get(site_id)
                .map(|entry| entry.component.clone())
                .ok_or_else(|| CoreError::PluginNotFound(site_id.to_string()))?
        };

        // Fresh Store per call enforces clean isolation between plugin invocations.
        let mut store = Store::new(&self.engine, HostState::default());
        let instance = SiteWorld::instantiate(&mut store, &component, &self.linker)
            .map_err(|e| CoreError::Plugin(format!("Failed to instantiate plugin {site_id}: {e}")))?;

        instance
            .raven_plugin_site_plugin()
            .call_ping(&mut store, input)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} ping failed: {e}")))
    }

    pub fn loaded_plugins(&self) -> Vec<PluginSummary> {
        let guard = match self.plugins.read() {
            Ok(g) => g,
            Err(_) => return Vec::new(),
        };
        let mut list: Vec<PluginSummary> = guard.values().map(|p| p.summary.clone()).collect();
        list.sort_by(|a, b| a.id.cmp(&b.id));
        list
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    #[test]
    fn host_kit_helpers_work() {
        let mut host = HostState::default();
        assert_eq!(
            raven::plugin::host_kit::Host::normalize_url(
                &mut host,
                "  https://Example.COM/path#frag ".to_string()
            ),
            "https://example.com/path"
        );
        let hash = raven::plugin::host_kit::Host::sha256_hex(
            &mut host,
            "https://example.com/path".to_string(),
        );
        assert_eq!(hash.len(), 64);
    }

    #[test]
    fn loads_and_pings_sample_echo_component_if_built() {
        let wasm_path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../plugins/sample-echo/target/wasm32-wasip2/release/sample_echo.wasm");
        if !wasm_path.is_file() {
            eprintln!("Skipping wasm component test (not built yet): {}", wasm_path.display());
            return;
        }
        let bytes = std::fs::read(&wasm_path).expect("read sample_echo.wasm");
        let host = WasmPluginHost::new().expect("create host");
        let summary = host.load_component(&bytes).expect("load component");
        assert_eq!(summary.id, "sample-echo");
        assert_eq!(summary.primary_kind, "COMIC");

        let reply = host
            .ping("sample-echo", "https://Example.COM/path#frag")
            .expect("ping plugin");
        let expected_hash = hex::encode(Sha256::digest(b"https://example.com/path"));
        assert_eq!(reply, format!("echo|https://example.com/path|{expected_hash}"));
    }
}
