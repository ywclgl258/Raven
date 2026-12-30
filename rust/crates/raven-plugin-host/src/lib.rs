pub mod cache;
pub mod kit;
pub mod manifest;
pub mod transport;

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, RwLock};
use std::time::Instant;

use raven_model::{CoreError, PluginSummary};
use wasmtime::component::{bindgen, Component, HasSelf, Linker, ResourceTable};
use wasmtime::{Config, Engine, Store};
use wasmtime_wasi::{WasiCtx, WasiCtxView, WasiView};

pub use cache::CompiledArtifactCache;
pub use manifest::{
    verify_plugin_wasm_bytes, verify_signed_manifest, ManifestError, PluginIndexManifest,
    PluginManifestEntry, SignedPluginManifest, MAX_PLUGIN_WASM_BYTES, PLUGIN_MANIFEST_SCHEMA_V2,
    TARGET_PLUGIN_WASM_BYTES, WIT_CONTRACT_VERSION,
};
pub use transport::{
    is_host_allowed, resolve_account_bucket, HostHttpRequest, HostHttpResponse,
    InMemoryPluginSessionVault, PluginHttpTransport, PluginSessionVault, RavenNetPluginTransport,
    PageSession, PageSessionSource, TransportError,
};

pub const DEFAULT_CALL_FUEL: u64 = 100_000_000;

bindgen!({
    path: "../../wit",
    world: "site-world",
});

pub use raven::plugin::types::{
    AuthMode, CommentPage, DirectoryPage, FeedPage, FeedRequest, GalleryDetail, GalleryPageInfo,
    HomeFeed, HomeSection, MediaCard, MediaKind as WitMediaKind, NovelChapterContent, NovelDetail,
    PluginError, PluginErrorCode, ResolvedLink, SeriesDetail, SiteDescriptor, StripSlice,
    VideoDetail,
};

struct HostState {
    site_id: Option<String>,
    wasi_ctx: WasiCtx,
    resource_table: ResourceTable,
    allowed_hosts: Vec<String>,
    media_hosts: Vec<String>,
    account_bucket: String,
    http_transport: Option<Arc<dyn PluginHttpTransport>>,
    session_vault: Arc<dyn PluginSessionVault>,
}

impl HostState {
    fn new(
        allowed_hosts: Vec<String>,
        media_hosts: Vec<String>,
        account_bucket: String,
        http_transport: Option<Arc<dyn PluginHttpTransport>>,
        session_vault: Arc<dyn PluginSessionVault>,
    ) -> Self {
        Self {
            site_id: None,
            // Strictly zero-capability sandbox: no preopens, no env, no stdio, no raw sockets.
            wasi_ctx: WasiCtx::builder().build(),
            resource_table: ResourceTable::new(),
            allowed_hosts,
            media_hosts,
            account_bucket,
            http_transport,
            session_vault,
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
        kit::normalize_url(&raw)
    }

    fn resolve_url(&mut self, base: String, relative: String) -> Option<String> {
        kit::resolve_url(&base, &relative)
    }

    fn clean_text(&mut self, raw: String) -> String {
        kit::clean_text(&raw)
    }

    fn decode_html_entities(&mut self, raw: String) -> String {
        kit::decode_html_entities(&raw)
    }

    fn encode_path_segment(&mut self, raw: String) -> String {
        kit::encode_path_segment(&raw)
    }

    fn encode_query_param(&mut self, raw: String) -> String {
        kit::encode_query_param(&raw)
    }

    fn decode_url_component(&mut self, raw: String) -> String {
        kit::decode_url_component(&raw)
    }

    fn deduplicate_image_ext(&mut self, raw: String) -> String {
        kit::deduplicate_image_ext(&raw)
    }

    fn strip_fragment(&mut self, raw: String) -> String {
        kit::strip_fragment(&raw)
    }

    fn html_select_text(&mut self, html: String, selector: String) -> Vec<String> {
        kit::html_select_text(&html, &selector)
    }

    fn html_select_attr(&mut self, html: String, selector: String, attr: String) -> Vec<String> {
        kit::html_select_attr(&html, &selector, &attr)
    }

    fn html_select_html(&mut self, html: String, selector: String) -> Vec<String> {
        kit::html_select_html(&html, &selector)
    }

    fn html_select_first_text(&mut self, html: String, selector: String) -> Option<String> {
        kit::html_select_first_text(&html, &selector)
    }

    fn html_select_first_attr(
        &mut self,
        html: String,
        selector: String,
        attr: String,
    ) -> Option<String> {
        kit::html_select_first_attr(&html, &selector, &attr)
    }

    fn regex_find(&mut self, pattern: String, input: String, group: u32) -> Option<String> {
        kit::regex_find(&pattern, &input, group)
    }

    fn regex_find_all(&mut self, pattern: String, input: String, group: u32) -> Vec<String> {
        kit::regex_find_all(&pattern, &input, group)
    }

    fn regex_replace_all(&mut self, pattern: String, input: String, replacement: String) -> String {
        kit::regex_replace_all(&pattern, &input, &replacement)
    }

    fn base62_unpack(&mut self, source: String) -> String {
        kit::base62_unpack(&source)
    }

    fn base62_unpack_all(&mut self, html: String) -> Vec<String> {
        kit::base62_unpack_all(&html)
    }

    fn js_extract_brace_object(&mut self, source: String, marker: String) -> Option<String> {
        kit::js_extract_brace_object(&source, &marker)
    }

    fn js_extract_string_var(&mut self, source: String, var_name: String) -> Option<String> {
        kit::js_extract_string_var(&source, &var_name)
    }

    fn js_unescape_string(&mut self, raw: String) -> String {
        kit::js_unescape_string(&raw)
    }

    fn json_get_string(&mut self, json: String, path: String) -> Option<String> {
        kit::json_get_string(&json, &path)
    }

    fn json_get_i64(&mut self, json: String, path: String) -> Option<i64> {
        kit::json_get_i64(&json, &path)
    }

    fn json_get_bool(&mut self, json: String, path: String) -> Option<bool> {
        kit::json_get_bool(&json, &path)
    }

    fn json_get_array(&mut self, json: String, path: String) -> Vec<String> {
        kit::json_get_array(&json, &path)
    }

    fn md5_hex(&mut self, input: String) -> String {
        kit::md5_hex(&input)
    }

    fn sha256_hex(&mut self, input: String) -> String {
        kit::sha256_hex(&input)
    }

    fn hmac_sha256_hex(&mut self, key: String, input: String) -> String {
        kit::hmac_sha256_hex(&key, &input)
    }

    fn base64_encode(&mut self, input: Vec<u8>) -> String {
        kit::base64_encode(&input)
    }

    fn base64_decode(&mut self, input: String) -> Option<Vec<u8>> {
        kit::base64_decode(&input)
    }

    fn aes256_gcm_decrypt(
        &mut self,
        key: Vec<u8>,
        nonce: Vec<u8>,
        ciphertext: Vec<u8>,
        aad: Vec<u8>,
    ) -> Option<Vec<u8>> {
        kit::aes256_gcm_decrypt(&key, &nonce, &ciphertext, &aad)
    }
}

impl raven::plugin::host_http::Host for HostState {
    fn send(
        &mut self,
        req: raven::plugin::types::HttpRequest,
    ) -> Result<raven::plugin::types::HttpResponse, PluginError> {
        if !is_host_allowed(&req.url, &self.allowed_hosts, &self.media_hosts) {
            return Err(PluginError {
                code: PluginErrorCode::HostNotAllowed,
                detail: format!("Host not allowed for plugin bucket '{}': {}", self.account_bucket, req.url),
                retry_after_secs: None,
            });
        }
        let Some(transport) = self.http_transport.as_ref() else {
            return Err(PluginError {
                code: PluginErrorCode::Unsupported,
                detail: "HTTP transport is not configured on plugin host".to_string(),
                retry_after_secs: None,
            });
        };
        let host_req = HostHttpRequest {
            method: req.method,
            url: req.url,
            headers: req.headers.into_iter().map(|kv| (kv.key, kv.value)).collect(),
            body: req.body,
            profile: req.profile,
            timeout_ms: req.timeout_ms,
        };
        match transport.send_for_site(self.site_id.as_deref(), &host_req) {
            Ok(resp) => Ok(raven::plugin::types::HttpResponse {
                status: resp.status,
                final_url: resp.final_url,
                headers: resp
                    .headers
                    .into_iter()
                    .map(|(key, value)| raven::plugin::types::KvPair { key, value })
                    .collect(),
                body: resp.body,
            }),
            Err(TransportError::RateLimited {
                detail,
                retry_after_secs,
            }) => Err(PluginError {
                code: PluginErrorCode::RateLimited,
                detail,
                retry_after_secs,
            }),
            Err(TransportError::InvalidInput(detail)) => Err(PluginError {
                code: PluginErrorCode::InvalidInput,
                detail,
                retry_after_secs: None,
            }),
            Err(TransportError::Network(detail)) => Err(PluginError {
                code: PluginErrorCode::Network,
                detail,
                retry_after_secs: None,
            }),
        }
    }
}

impl raven::plugin::host_session::Host for HostState {
    fn get_secret(&mut self, key: String) -> Option<String> {
        self.session_vault.get_secret(&self.account_bucket, &key)
    }

    fn put_secret(&mut self, key: String, value: String) -> Result<(), PluginError> {
        self.session_vault
            .put_secret(&self.account_bucket, &key, &value)
            .map_err(|detail| PluginError {
                code: PluginErrorCode::Internal,
                detail,
                retry_after_secs: None,
            })
    }

    fn delete_secret(&mut self, key: String) -> Result<(), PluginError> {
        self.session_vault
            .delete_secret(&self.account_bucket, &key)
            .map_err(|detail| PluginError {
                code: PluginErrorCode::Internal,
                detail,
                retry_after_secs: None,
            })
    }
}

impl raven::plugin::types::Host for HostState {}

fn media_kind_label(kind: WitMediaKind) -> &'static str {
    match kind {
        WitMediaKind::Video => "VIDEO",
        WitMediaKind::Comic => "COMIC",
        WitMediaKind::SerialComic => "SERIAL_COMIC",
        WitMediaKind::Photo => "PHOTO",
        WitMediaKind::Audio => "AUDIO",
        WitMediaKind::Novel => "NOVEL",
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LoadMetrics {
    pub cache_hit: bool,
    pub compile_or_load_ms: f64,
}

struct LoadedPlugin {
    summary: PluginSummary,
    descriptor: SiteDescriptor,
    account_bucket: String,
    component: Component,
}

pub struct WasmPluginHost {
    engine: Engine,
    linker: Linker<HostState>,
    artifact_cache: Option<CompiledArtifactCache>,
    http_transport: Option<Arc<dyn PluginHttpTransport>>,
    session_vault: Arc<dyn PluginSessionVault>,
    call_fuel: u64,
    plugins: RwLock<HashMap<String, LoadedPlugin>>,
}

impl WasmPluginHost {
    pub fn new() -> Result<Self, CoreError> {
        Self::with_options(None, None, None)
    }

    pub fn with_options(
        cache_dir: Option<PathBuf>,
        http_transport: Option<Arc<dyn PluginHttpTransport>>,
        session_vault: Option<Arc<dyn PluginSessionVault>>,
    ) -> Result<Self, CoreError> {
        let mut config = Config::new();
        config.wasm_component_model(true);
        config.consume_fuel(true);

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
        SiteWorld::add_to_linker::<_, HasSelf<_>>(&mut linker, |state| state)
            .map_err(|e| CoreError::Plugin(format!("Failed to link WIT v1.0 imports: {e}")))?;

        Ok(Self {
            engine,
            linker,
            artifact_cache: cache_dir.map(CompiledArtifactCache::new),
            http_transport,
            session_vault: session_vault.unwrap_or_else(|| Arc::new(InMemoryPluginSessionVault::default())),
            call_fuel: DEFAULT_CALL_FUEL,
            plugins: RwLock::new(HashMap::new()),
        })
    }

    fn new_store(
        &self,
        allowed_hosts: Vec<String>,
        media_hosts: Vec<String>,
        account_bucket: String,
    ) -> Result<Store<HostState>, CoreError> {
        let mut store = Store::new(
            &self.engine,
            HostState::new(
                allowed_hosts,
                media_hosts,
                account_bucket,
                self.http_transport.clone(),
                Arc::clone(&self.session_vault),
            ),
        );
        store
            .set_fuel(self.call_fuel)
            .map_err(|e| CoreError::Plugin(format!("Failed to set Wasmtime fuel: {e}")))?;
        Ok(store)
    }

    pub fn load_component(&self, wasm_bytes: &[u8]) -> Result<PluginSummary, CoreError> {
        Ok(self.load_component_with_metrics(wasm_bytes)?.0)
    }

    pub fn load_component_verified(
        &self,
        entry: &PluginManifestEntry,
        wasm_bytes: &[u8],
    ) -> Result<(PluginSummary, LoadMetrics), CoreError> {
        verify_plugin_wasm_bytes(entry, wasm_bytes)
            .map_err(|e| CoreError::Plugin(format!("Plugin verification failed: {e}")))?;
        self.load_component_for(wasm_bytes, &entry.id, &entry.primary_kind)
    }

    /// Bundled components have already passed the platform's pinned byte digest check.
    /// Check their descriptors in the same pre-registration path as signed downloads.
    pub fn load_component_for(
        &self,
        wasm_bytes: &[u8],
        expected_id: &str,
        expected_kind: &str,
    ) -> Result<(PluginSummary, LoadMetrics), CoreError> {
        self.load_component_checked(wasm_bytes, Some((expected_id, expected_kind)))
    }

    pub fn load_component_with_metrics(
        &self,
        wasm_bytes: &[u8],
    ) -> Result<(PluginSummary, LoadMetrics), CoreError> {
        self.load_component_checked(wasm_bytes, None)
    }

    /// Dropping the caller while a blocking worker compiles must not change the registry.
    pub async fn load_component_for_async(
        self: &Arc<Self>,
        bytes: Vec<u8>,
        expected_id: String,
        expected_kind: String,
    ) -> Result<(PluginSummary, LoadMetrics), CoreError> {
        let host = Arc::clone(self);
        let prepared = tokio::task::spawn_blocking(move || {
            host.prepare_component(&bytes, Some((&expected_id, &expected_kind)))
        })
        .await
        .map_err(|e| CoreError::Internal(format!("Plugin load task failed: {e}")))??;
        self.publish_component(prepared)
    }

    fn load_component_checked(
        &self,
        wasm_bytes: &[u8],
        expected: Option<(&str, &str)>,
    ) -> Result<(PluginSummary, LoadMetrics), CoreError> {
        self.publish_component(self.prepare_component(wasm_bytes, expected)?)
    }

    fn prepare_component(
        &self,
        wasm_bytes: &[u8],
        expected: Option<(&str, &str)>,
    ) -> Result<(LoadedPlugin, LoadMetrics), CoreError> {
        let start = Instant::now();
        let (component, cache_hit) = if let Some(cache) = self.artifact_cache.as_ref() {
            cache
                .load_or_compile(&self.engine, wasm_bytes)
                .map_err(CoreError::Plugin)?
        } else {
            let comp = Component::new(&self.engine, wasm_bytes)
                .map_err(|e| CoreError::Plugin(format!("Failed to compile WASM component: {e}")))?;
            (comp, false)
        };
        let compile_or_load_ms = start.elapsed().as_secs_f64() * 1000.0;

        let mut store = self.new_store(Vec::new(), Vec::new(), String::new())?;
        let instance = SiteWorld::instantiate(&mut store, &component, &self.linker)
            .map_err(|e| CoreError::Plugin(format!("Failed to instantiate WASM plugin: {e}")))?;

        let desc = instance
            .raven_plugin_core()
            .call_descriptor(&mut store)
            .map_err(|e| CoreError::Plugin(format!("Failed to read plugin descriptor: {e}")))?;

        let account_bucket = resolve_account_bucket(&desc.id, &desc.account_bucket);
        let summary = PluginSummary {
            id: desc.id.clone(),
            name: desc.name.clone(),
            primary_kind: media_kind_label(desc.primary_kind).to_string(),
            version: desc.version.clone(),
        };

        // Reject mismatched descriptors before replacing any active component.
        if let Some((expected_id, expected_kind)) = expected {
            if summary.id != expected_id || summary.primary_kind != expected_kind {
                return Err(CoreError::Plugin(format!(
                    "Plugin descriptor mismatch: expected {expected_id}/{expected_kind}, got {}/{}",
                    summary.id, summary.primary_kind
                )));
            }
        }

        Ok((
            LoadedPlugin {
                summary,
                descriptor: desc,
                account_bucket,
                component,
            },
            LoadMetrics {
                cache_hit,
                compile_or_load_ms,
            },
        ))
    }

    fn publish_component(
        &self,
        (plugin, metrics): (LoadedPlugin, LoadMetrics),
    ) -> Result<(PluginSummary, LoadMetrics), CoreError> {
        let summary = plugin.summary.clone();
        self.plugins
            .write()
            .map_err(|_| CoreError::Internal("Plugin registry lock poisoned".to_string()))?
            .insert(summary.id.clone(), plugin);
        Ok((summary, metrics))
    }

    fn instantiate_plugin(
        &self,
        site_id: &str,
    ) -> Result<(Store<HostState>, SiteWorld), CoreError> {
        let (component, allowed_hosts, media_hosts, account_bucket) = {
            let guard = self
                .plugins
                .read()
                .map_err(|_| CoreError::Internal("Plugin registry lock poisoned".to_string()))?;
            let entry = guard
                .get(site_id)
                .ok_or_else(|| CoreError::PluginNotFound(site_id.to_string()))?;
            (
                entry.component.clone(),
                entry.descriptor.allowed_hosts.clone(),
                entry.descriptor.media_hosts.clone(),
                entry.account_bucket.clone(),
            )
        };
        let mut store = self.new_store(allowed_hosts, media_hosts, account_bucket)?;
        // Bound by the catalog lookup. Neither a guest-supplied URL nor its account bucket selects a session.
        store.data_mut().site_id = Some(site_id.to_owned());
        let instance = SiteWorld::instantiate(&mut store, &component, &self.linker)
            .map_err(|e| CoreError::Plugin(format!("Failed to instantiate plugin {site_id}: {e}")))?;
        Ok((store, instance))
    }

    pub fn descriptor(&self, site_id: &str) -> Result<SiteDescriptor, CoreError> {
        let guard = self
            .plugins
            .read()
            .map_err(|_| CoreError::Internal("Plugin registry lock poisoned".to_string()))?;
        guard
            .get(site_id)
            .map(|p| p.descriptor.clone())
            .ok_or_else(|| CoreError::PluginNotFound(site_id.to_string()))
    }

    pub fn ping(&self, site_id: &str, input: &str) -> Result<String, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_core()
            .call_ping(&mut store, input)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} ping failed: {e}")))
    }

    pub fn call_resolve_link(
        &self,
        site_id: &str,
        raw_url: &str,
    ) -> Result<Result<Option<ResolvedLink>, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_core()
            .call_resolve_link(&mut store, raw_url)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} resolve_link trapped: {e}")))
    }

    pub fn call_load_home(
        &self,
        site_id: &str,
        language: &str,
        media_kind: Option<&str>,
    ) -> Result<Result<HomeFeed, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_home(&mut store, language, media_kind)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_home trapped: {e}")))
    }

    pub fn call_load_feed(
        &self,
        site_id: &str,
        req: &FeedRequest,
    ) -> Result<Result<FeedPage, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_feed(&mut store, req)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_feed trapped: {e}")))
    }

    pub fn call_search(
        &self,
        site_id: &str,
        req: &FeedRequest,
    ) -> Result<Result<FeedPage, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_search(&mut store, req)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} search trapped: {e}")))
    }

    pub fn call_load_video_detail(
        &self,
        site_id: &str,
        url: &str,
    ) -> Result<Result<VideoDetail, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_video_detail(&mut store, url)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_video_detail trapped: {e}")))
    }

    pub fn call_load_gallery_detail(
        &self,
        site_id: &str,
        url: &str,
    ) -> Result<Result<GalleryDetail, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_gallery_detail(&mut store, url)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_gallery_detail trapped: {e}")))
    }

    pub fn call_load_gallery_page(
        &self,
        site_id: &str,
        page_url: &str,
        prefer_original: bool,
        force_reload: bool,
    ) -> Result<Result<GalleryPageInfo, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_gallery_page(&mut store, page_url, prefer_original, force_reload)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_gallery_page trapped: {e}")))
    }

    pub fn call_load_novel_detail(
        &self,
        site_id: &str,
        url: &str,
    ) -> Result<Result<NovelDetail, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_novel_detail(&mut store, url)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_novel_detail trapped: {e}")))
    }

    pub fn call_load_novel_chapter(
        &self,
        site_id: &str,
        chapter_url: &str,
    ) -> Result<Result<NovelChapterContent, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_novel_chapter(&mut store, chapter_url)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_novel_chapter trapped: {e}")))
    }

    pub fn call_load_directory(
        &self,
        site_id: &str,
        scope: &str,
        page: u32,
    ) -> Result<Result<DirectoryPage, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_directory(&mut store, scope, page)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_directory trapped: {e}")))
    }

    pub fn call_load_series(
        &self,
        site_id: &str,
        url: &str,
    ) -> Result<Result<SeriesDetail, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_series(&mut store, url)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_series trapped: {e}")))
    }

    pub fn call_load_comments(
        &self,
        site_id: &str,
        target_id: &str,
        page: u32,
    ) -> Result<Result<CommentPage, PluginError>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_sources()
            .call_load_comments(&mut store, target_id, page)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} load_comments trapped: {e}")))
    }

    pub fn call_get_auth_mode(&self, site_id: &str) -> Result<AuthMode, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_auth()
            .call_get_auth_mode(&mut store)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} get_auth_mode trapped: {e}")))
    }

    pub fn call_reload_url_on_error(
        &self,
        site_id: &str,
        page_url: &str,
        status_code: u16,
    ) -> Result<Option<String>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_media()
            .call_reload_url_on_error(&mut store, page_url, status_code)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} reload_url_on_error trapped: {e}")))
    }

    pub fn call_default_cookies(
        &self,
        site_id: &str,
        host: &str,
    ) -> Result<Vec<(String, String)>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        let list = instance
            .raven_plugin_auth()
            .call_default_cookies(&mut store, host)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} default_cookies failed: {e}")))?;
        Ok(list.into_iter().map(|kv| (kv.key, kv.value)).collect())
    }

    pub fn call_plan_unscramble(
        &self,
        site_id: &str,
        chapter_id: i64,
        filename_stem: &str,
        width: u32,
        height: u32,
    ) -> Result<Vec<StripSlice>, CoreError> {
        let (mut store, instance) = self.instantiate_plugin(site_id)?;
        instance
            .raven_plugin_media()
            .call_plan_unscramble(&mut store, chapter_id, filename_stem, width, height)
            .map_err(|e| CoreError::Plugin(format!("Plugin {site_id} plan_unscramble failed: {e}")))
    }

    pub fn loaded_as(&self, site_id: &str, kind: &str) -> Result<bool, CoreError> {
        let plugins = self.plugins.read()
            .map_err(|_| CoreError::Plugin("Plugin registry lock poisoned".into()))?;
        Ok(plugins.get(site_id).is_some_and(|p| p.summary.primary_kind == kind))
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
