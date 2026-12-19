use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

use bytes::Bytes;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::error::ProxyError;

/// Optional streaming cache budget (512 MiB), matching v1 `DownloadCaches.STREAM_CACHE_MAX_BYTES`.
pub const OPTIONAL_STREAM_MAX_BYTES: usize = 512 * 1024 * 1024;

/// MP4 seek cache budget (64 MiB), matching v1 `DownloadCaches.MP4_SEEK_CACHE_MAX_BYTES`.
pub const MP4_SEEK_MAX_BYTES: usize = 64 * 1024 * 1024;

/// HLS VOD seek cache budget (32 MiB), matching v1 `DownloadCaches.HLS_SEEK_CACHE_MAX_BYTES`.
pub const HLS_VOD_SEEK_MAX_BYTES: usize = 32 * 1024 * 1024;

/// Maximum per-segment size stored in the HLS VOD seek cache (2 MiB), matching v1
/// `HlsSeekSession.SEGMENT_FRAGMENT_BYTES`.
pub const HLS_VOD_SEGMENT_MAX_BYTES: usize = 2 * 1024 * 1024;

/// Four strictly isolated playback/download cache tiers matching v1 `DownloadCaches.kt`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum CacheTier {
    /// Permanent offline downloads (`NoOp` eviction; never contacts upstream on miss when
    /// `allow_upstream == false`).
    PermanentOffline,
    /// Optional online stream cache (512 MiB LRU; writes disabled when incognito or toggle off).
    OptionalStream,
    /// Per-session MP4 seek cache (64 MiB LRU; switching `session_key` evicts prior session).
    Mp4Seek,
    /// Per-session HLS VOD seek cache (32 MiB LRU, 2 MiB per segment; VOD `#EXT-X-ENDLIST` only).
    HlsVodSeek,
}

/// Cached payload returned on a tier lookup.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CacheEntry {
    pub data: Bytes,
    pub content_type: Option<String>,
}

/// Optional per-tier disk backing directories.
#[derive(Debug, Clone, Default)]
pub struct CacheDiskDirs {
    pub permanent_offline: Option<PathBuf>,
    pub optional_stream: Option<PathBuf>,
    pub mp4_seek: Option<PathBuf>,
    pub hls_vod_seek: Option<PathBuf>,
}

/// Configurable budgets and optional disk backing paths for [`MediaCacheManager`].
#[derive(Debug, Clone)]
pub struct CacheConfig {
    pub optional_stream_max_bytes: usize,
    pub mp4_seek_max_bytes: usize,
    pub hls_vod_seek_max_bytes: usize,
    pub hls_vod_segment_max_bytes: usize,
    pub disk_dirs: CacheDiskDirs,
}

impl Default for CacheConfig {
    fn default() -> Self {
        Self {
            optional_stream_max_bytes: OPTIONAL_STREAM_MAX_BYTES,
            mp4_seek_max_bytes: MP4_SEEK_MAX_BYTES,
            hls_vod_seek_max_bytes: HLS_VOD_SEEK_MAX_BYTES,
            hls_vod_segment_max_bytes: HLS_VOD_SEGMENT_MAX_BYTES,
            disk_dirs: CacheDiskDirs::default(),
        }
    }
}

/// Per-write privacy and session controls checked before writing to a cache tier.
#[derive(Debug, Clone, Copy)]
pub struct CacheWriteOptions<'a> {
    pub incognito: bool,
    pub stream_cache_enabled: bool,
    pub seek_cache_enabled: bool,
    pub session_key: Option<&'a str>,
    pub hls_session_prefix: Option<&'a str>,
}

impl<'a> Default for CacheWriteOptions<'a> {
    fn default() -> Self {
        Self {
            incognito: false,
            stream_cache_enabled: false,
            seek_cache_enabled: false,
            session_key: None,
            hls_session_prefix: None,
        }
    }
}

/// Returns `true` only when `text` contains an `#EXT-X-ENDLIST` tag on its own line (VOD).
///
/// Sliding-window live and event playlists without `#EXT-X-ENDLIST` return `false` and must
/// never be written into the `HlsVodSeek` cache.
pub fn is_vod_hls_playlist(text: &str) -> bool {
    text.trim_start_matches('\u{feff}')
        .lines()
        .any(|line| line.trim() == "#EXT-X-ENDLIST")
}

struct StoredEntry {
    data: Bytes,
    content_type: Option<String>,
    last_used_seq: u64,
    disk_data_path: Option<PathBuf>,
    disk_ct_path: Option<PathBuf>,
}

struct TierStore {
    entries: HashMap<String, StoredEntry>,
    /// `None` means no eviction (`PermanentOffline` tier).
    max_bytes: Option<usize>,
    current_bytes: usize,
    seq: u64,
    disk_dir: Option<PathBuf>,
}

impl TierStore {
    fn new(max_bytes: Option<usize>, disk_dir: Option<PathBuf>) -> Self {
        Self {
            entries: HashMap::new(),
            max_bytes,
            current_bytes: 0,
            seq: 0,
            disk_dir,
        }
    }

    fn get(&mut self, key: &str) -> Option<CacheEntry> {
        self.seq = self.seq.wrapping_add(1);
        let next_seq = self.seq;
        let entry = self.entries.get_mut(key)?;
        entry.last_used_seq = next_seq;
        Some(CacheEntry {
            data: entry.data.clone(),
            content_type: entry.content_type.clone(),
        })
    }

    fn insert(
        &mut self,
        key: String,
        data: Bytes,
        content_type: Option<String>,
    ) -> Option<(Option<PathBuf>, Option<PathBuf>, Vec<PathBuf>)> {
        let size = data.len();
        if let Some(limit) = self.max_bytes {
            if size > limit {
                return None;
            }
        }

        let mut files_to_remove = Vec::new();
        if let Some(prev) = self.entries.remove(&key) {
            self.current_bytes = self.current_bytes.saturating_sub(prev.data.len());
            push_paths(&mut files_to_remove, prev.disk_data_path, prev.disk_ct_path);
        }

        if let Some(limit) = self.max_bytes {
            while self.current_bytes.saturating_add(size) > limit {
                let Some(lru_key) = self
                    .entries
                    .iter()
                    .min_by_key(|(_, entry)| entry.last_used_seq)
                    .map(|(k, _)| k.clone())
                else {
                    break;
                };
                if let Some(evicted) = self.entries.remove(&lru_key) {
                    self.current_bytes = self.current_bytes.saturating_sub(evicted.data.len());
                    push_paths(
                        &mut files_to_remove,
                        evicted.disk_data_path,
                        evicted.disk_ct_path,
                    );
                }
            }
        }

        let (disk_data_path, disk_ct_path) = self
            .disk_dir
            .as_deref()
            .map(|dir| {
                let hash = hash_key(&key);
                (
                    Some(dir.join(format!("{hash}.bin"))),
                    Some(dir.join(format!("{hash}.ct"))),
                )
            })
            .unwrap_or((None, None));

        self.seq = self.seq.wrapping_add(1);
        let next_seq = self.seq;
        self.current_bytes = self.current_bytes.saturating_add(size);
        self.entries.insert(
            key,
            StoredEntry {
                data,
                content_type,
                last_used_seq: next_seq,
                disk_data_path: disk_data_path.clone(),
                disk_ct_path: disk_ct_path.clone(),
            },
        );
        Some((disk_data_path, disk_ct_path, files_to_remove))
    }

    fn remove(&mut self, key: &str) -> (bool, Vec<PathBuf>) {
        let mut files = Vec::new();
        if let Some(entry) = self.entries.remove(key) {
            self.current_bytes = self.current_bytes.saturating_sub(entry.data.len());
            push_paths(&mut files, entry.disk_data_path, entry.disk_ct_path);
            (true, files)
        } else {
            (false, files)
        }
    }

    fn clear(&mut self) -> (usize, Vec<PathBuf>) {
        let count = self.entries.len();
        let mut files = Vec::new();
        for (_, entry) in self.entries.drain() {
            push_paths(&mut files, entry.disk_data_path, entry.disk_ct_path);
        }
        self.current_bytes = 0;
        (count, files)
    }

    fn remove_prefix(&mut self, prefix: &str) -> (usize, Vec<PathBuf>) {
        let keys: Vec<String> = self
            .entries
            .keys()
            .filter(|k| k.starts_with(prefix))
            .cloned()
            .collect();
        let mut files = Vec::new();
        for key in &keys {
            if let Some(entry) = self.entries.remove(key) {
                self.current_bytes = self.current_bytes.saturating_sub(entry.data.len());
                push_paths(&mut files, entry.disk_data_path, entry.disk_ct_path);
            }
        }
        (keys.len(), files)
    }

    fn active_disk_paths(&self) -> Vec<PathBuf> {
        let mut paths = Vec::new();
        for entry in self.entries.values() {
            if let Some(ref p) = entry.disk_data_path {
                paths.push(p.clone());
            }
            if let Some(ref p) = entry.disk_ct_path {
                paths.push(p.clone());
            }
        }
        paths
    }
}

struct CacheState {
    permanent_offline: TierStore,
    optional_stream: TierStore,
    mp4_seek: TierStore,
    hls_vod_seek: TierStore,
    active_mp4_session: Option<String>,
    hls_leases: HashMap<String, usize>,
    hls_vod_state: HashMap<String, bool>,
}

impl CacheState {
    fn tier_mut(&mut self, tier: CacheTier) -> &mut TierStore {
        match tier {
            CacheTier::PermanentOffline => &mut self.permanent_offline,
            CacheTier::OptionalStream => &mut self.optional_stream,
            CacheTier::Mp4Seek => &mut self.mp4_seek,
            CacheTier::HlsVodSeek => &mut self.hls_vod_seek,
        }
    }

    fn tier(&self, tier: CacheTier) -> &TierStore {
        match tier {
            CacheTier::PermanentOffline => &self.permanent_offline,
            CacheTier::OptionalStream => &self.optional_stream,
            CacheTier::Mp4Seek => &self.mp4_seek,
            CacheTier::HlsVodSeek => &self.hls_vod_seek,
        }
    }
}

struct CacheInner {
    state: Mutex<CacheState>,
    hls_segment_max_bytes: usize,
    permanent_disk_dir: Option<PathBuf>,
    hls_disk_dir: Option<PathBuf>,
}

impl CacheInner {
    fn lock_state(&self) -> std::sync::MutexGuard<'_, CacheState> {
        match self.state.lock() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        }
    }
}

/// RAII lease guarding an active `HlsVodSeek` playback session prefix.
///
/// When the last lease for a prefix is dropped (or released explicitly), all cached entries
/// and backing files matching that prefix are purged immediately.
pub struct HlsSessionLease {
    inner: Arc<CacheInner>,
    session_prefix: String,
    released: bool,
}

impl HlsSessionLease {
    /// Returns the session prefix guarded by this lease.
    pub fn session_prefix(&self) -> &str {
        &self.session_prefix
    }

    /// Explicitly releases the lease early, returning the number of purged cache entries if the
    /// lease count reached zero.
    pub fn release(mut self) -> usize {
        self.released = true;
        release_hls_lease_inner(&self.inner, &self.session_prefix)
    }
}

impl Drop for HlsSessionLease {
    fn drop(&mut self) {
        if !self.released {
            self.released = true;
            let _ = release_hls_lease_inner(&self.inner, &self.session_prefix);
        }
    }
}

/// Strictly isolated 4-tier media cache manager matching v1 `DownloadCaches.kt`.
#[derive(Clone)]
pub struct MediaCacheManager {
    inner: Arc<CacheInner>,
}

impl Default for MediaCacheManager {
    fn default() -> Self {
        Self::new()
    }
}

impl MediaCacheManager {
    /// Creates an in-memory cache manager with v1 default tier budgets.
    pub fn new() -> Self {
        Self {
            inner: build_inner(CacheConfig::default()),
        }
    }

    /// Creates a cache manager with custom budgets and optional disk backing directories.
    ///
    /// If `disk_dirs.hls_vod_seek` is configured, orphaned temporary files from a previous
    /// process are removed immediately.
    pub fn with_config(config: CacheConfig) -> Result<Self, ProxyError> {
        for dir in [
            config.disk_dirs.permanent_offline.as_deref(),
            config.disk_dirs.optional_stream.as_deref(),
            config.disk_dirs.mp4_seek.as_deref(),
            config.disk_dirs.hls_vod_seek.as_deref(),
        ]
        .into_iter()
        .flatten()
        {
            fs::create_dir_all(dir)?;
        }

        let manager = Self {
            inner: build_inner(config),
        };
        let _ = manager.cleanup_orphans()?;
        Ok(manager)
    }

    /// Returns the configured per-segment byte cap for the `HlsVodSeek` tier.
    pub fn hls_segment_max_bytes(&self) -> usize {
        self.inner.hls_segment_max_bytes
    }

    /// Returns the configured total byte cap for `tier` (`None` for `PermanentOffline`).
    pub fn tier_max_bytes(&self, tier: CacheTier) -> Option<usize> {
        self.inner.lock_state().tier(tier).max_bytes
    }

    /// Checks whether policy flags permit writing into `tier`.
    pub fn can_write(
        &self,
        tier: CacheTier,
        incognito: bool,
        stream_cache_enabled: bool,
        seek_cache_enabled: bool,
    ) -> bool {
        match tier {
            CacheTier::PermanentOffline => true,
            CacheTier::OptionalStream => stream_cache_enabled && !incognito,
            CacheTier::Mp4Seek | CacheTier::HlsVodSeek => seek_cache_enabled && !incognito,
        }
    }

    /// Seeds or persists an entry into the `PermanentOffline` tier (no eviction).
    pub fn put_permanent(
        &self,
        key: &str,
        data: Bytes,
        content_type: Option<String>,
    ) -> Result<(), ProxyError> {
        let disk_info = {
            let mut state = self.inner.lock_state();
            state
                .permanent_offline
                .insert(key.to_owned(), data.clone(), content_type.clone())
        };
        if let Some((data_path, ct_path, to_remove)) = disk_info {
            remove_files(&to_remove);
            write_entry_files(data_path.as_deref(), ct_path.as_deref(), &data, content_type.as_deref())?;
        }
        Ok(())
    }

    /// Looks up a cached entry in `tier`.
    ///
    /// For `CacheTier::Mp4Seek`, providing `session_key` enforces session isolation: switching to
    /// a new `session_key` automatically evicts all entries from the previous session.
    pub fn get(&self, tier: CacheTier, key: &str, session_key: Option<&str>) -> Option<CacheEntry> {
        if tier == CacheTier::Mp4Seek {
            let (hit, evicted) = {
                let mut state = self.inner.lock_state();
                let mut evicted = Vec::new();
                let scoped_key = if let Some(sk) = session_key {
                    if state.active_mp4_session.as_deref() != Some(sk) {
                        let (_, files) = state.mp4_seek.clear();
                        evicted = files;
                        state.active_mp4_session = Some(sk.to_owned());
                    }
                    scoped_mp4_key(sk, key)
                } else {
                    key.to_owned()
                };
                (state.mp4_seek.get(&scoped_key), evicted)
            };
            remove_files(&evicted);
            return hit;
        }

        let memory_hit = {
            let mut state = self.inner.lock_state();
            state.tier_mut(tier).get(key)
        };
        if memory_hit.is_some() {
            return memory_hit;
        }

        // Fall back to disk backing for PermanentOffline if persisted across restarts.
        if tier == CacheTier::PermanentOffline {
            if let Some(ref dir) = self.inner.permanent_disk_dir {
                if let Some(entry) = read_entry_from_disk(dir, key) {
                    let mut state = self.inner.lock_state();
                    let _ = state.permanent_offline.insert(
                        key.to_owned(),
                        entry.data.clone(),
                        entry.content_type.clone(),
                    );
                    return Some(entry);
                }
            }
        }
        None
    }

    /// Stores an entry in `tier` if permitted by privacy, session, and size policies.
    ///
    /// Returns `Ok(true)` if stored, `Ok(false)` if intentionally skipped by policy/budget.
    pub fn put(
        &self,
        tier: CacheTier,
        key: &str,
        data: Bytes,
        content_type: Option<String>,
        opts: CacheWriteOptions<'_>,
    ) -> Result<bool, ProxyError> {
        if !self.can_write(
            tier,
            opts.incognito,
            opts.stream_cache_enabled,
            opts.seek_cache_enabled,
        ) {
            return Ok(false);
        }

        if tier == CacheTier::HlsVodSeek {
            if data.len() > self.inner.hls_segment_max_bytes {
                return Ok(false);
            }
            if let Some(prefix) = opts.hls_session_prefix {
                let state = self.inner.lock_state();
                if state.hls_vod_state.get(prefix).copied() != Some(true) {
                    return Ok(false);
                }
            }
        }

        let (disk_info, evicted_from_switch) = {
            let mut state = self.inner.lock_state();
            let mut switched_files = Vec::new();
            let stored_key = if tier == CacheTier::Mp4Seek {
                if let Some(sk) = opts.session_key {
                    if state.active_mp4_session.as_deref() != Some(sk) {
                        let (_, files) = state.mp4_seek.clear();
                        switched_files = files;
                        state.active_mp4_session = Some(sk.to_owned());
                    }
                    scoped_mp4_key(sk, key)
                } else {
                    key.to_owned()
                }
            } else {
                key.to_owned()
            };

            let info = state
                .tier_mut(tier)
                .insert(stored_key, data.clone(), content_type.clone());
            (info, switched_files)
        };

        remove_files(&evicted_from_switch);
        let Some((data_path, ct_path, lru_evicted)) = disk_info else {
            return Ok(false);
        };
        remove_files(&lru_evicted);
        write_entry_files(
            data_path.as_deref(),
            ct_path.as_deref(),
            &data,
            content_type.as_deref(),
        )?;
        Ok(true)
    }

    /// Binds the `Mp4Seek` tier to `session_key`, immediately evicting all entries from any
    /// previous session. Returns the number of evicted entries.
    pub fn bind_mp4_session(&self, session_key: &str) -> usize {
        let (evicted_count, files) = {
            let mut state = self.inner.lock_state();
            if state.active_mp4_session.as_deref() == Some(session_key) {
                return 0;
            }
            state.active_mp4_session = Some(session_key.to_owned());
            state.mp4_seek.clear()
        };
        remove_files(&files);
        evicted_count
    }

    /// Records whether an HLS playlist for `session_prefix` is VOD (`#EXT-X-ENDLIST`).
    ///
    /// Once a session is observed as non-VOD (live/event), it stays non-VOD for its lifetime
    /// (matching v1 `HlsSeekSession.updateVod`).
    pub fn record_hls_playlist(&self, session_prefix: &str, playlist_text: &str) -> bool {
        let has_endlist = is_vod_hls_playlist(playlist_text);
        let mut state = self.inner.lock_state();
        let entry = state
            .hls_vod_state
            .entry(session_prefix.to_owned())
            .or_insert(has_endlist);
        *entry = *entry && has_endlist;
        *entry
    }

    /// Returns the observed VOD status for an HLS session prefix, if any playlist was seen.
    pub fn is_hls_session_vod(&self, session_prefix: &str) -> Option<bool> {
        self.inner
            .lock_state()
            .hls_vod_state
            .get(session_prefix)
            .copied()
    }

    /// Acquires an RAII lease for `session_prefix` in the `HlsVodSeek` cache tier.
    pub fn acquire_hls_lease(&self, session_prefix: &str) -> HlsSessionLease {
        {
            let mut state = self.inner.lock_state();
            *state
                .hls_leases
                .entry(session_prefix.to_owned())
                .or_insert(0) += 1;
        }
        HlsSessionLease {
            inner: Arc::clone(&self.inner),
            session_prefix: session_prefix.to_owned(),
            released: false,
        }
    }

    /// Decrements the active lease count for `session_prefix`.
    ///
    /// When the count reaches `0`, all cached entries and backing files matching `session_prefix`
    /// are purged immediately.
    pub fn release_hls_lease(&self, session_prefix: &str) -> usize {
        release_hls_lease_inner(&self.inner, session_prefix)
    }

    /// Returns the active lease count for `session_prefix`.
    pub fn active_hls_leases(&self, session_prefix: &str) -> usize {
        self.inner
            .lock_state()
            .hls_leases
            .get(session_prefix)
            .copied()
            .unwrap_or(0)
    }

    /// Removes a specific key from `tier`.
    pub fn remove(&self, tier: CacheTier, key: &str) -> bool {
        let (removed, files) = {
            let mut state = self.inner.lock_state();
            state.tier_mut(tier).remove(key)
        };
        remove_files(&files);
        removed
    }

    /// Removes all entries matching `prefix` from `tier`.
    pub fn purge_prefix(&self, tier: CacheTier, prefix: &str) -> usize {
        let (count, files) = {
            let mut state = self.inner.lock_state();
            state.tier_mut(tier).remove_prefix(prefix)
        };
        remove_files(&files);
        count
    }

    /// Clears all entries in `tier`.
    pub fn clear_tier(&self, tier: CacheTier) -> usize {
        let (count, files) = {
            let mut state = self.inner.lock_state();
            if tier == CacheTier::Mp4Seek {
                state.active_mp4_session = None;
            }
            if tier == CacheTier::HlsVodSeek {
                state.hls_leases.clear();
                state.hls_vod_state.clear();
            }
            state.tier_mut(tier).clear()
        };
        remove_files(&files);
        count
    }

    /// Total bytes currently retained in `tier`.
    pub fn tier_bytes(&self, tier: CacheTier) -> usize {
        self.inner.lock_state().tier(tier).current_bytes
    }

    /// Number of entries currently retained in `tier`.
    pub fn tier_entry_count(&self, tier: CacheTier) -> usize {
        self.inner.lock_state().tier(tier).entries.len()
    }

    /// Removes orphaned files from the `HlsVodSeek` disk directory that are not tracked by any
    /// active in-memory entry (matching v1 startup cleanup in `PlaybackTemporaryCaches.kt`).
    pub fn cleanup_orphans(&self) -> Result<usize, ProxyError> {
        let Some(ref dir) = self.inner.hls_disk_dir else {
            return Ok(0);
        };
        if !dir.is_dir() {
            return Ok(0);
        }
        let active = {
            let state = self.inner.lock_state();
            state.hls_vod_seek.active_disk_paths()
        };
        let mut removed = 0usize;
        for entry in fs::read_dir(dir)? {
            let entry = entry?;
            let path = entry.path();
            if path.is_file() && !active.iter().any(|p| p == &path) {
                if fs::remove_file(&path).is_ok() {
                    removed += 1;
                }
            }
        }
        Ok(removed)
    }
}

fn build_inner(config: CacheConfig) -> Arc<CacheInner> {
    let permanent_disk_dir = config.disk_dirs.permanent_offline.clone();
    let hls_disk_dir = config.disk_dirs.hls_vod_seek.clone();
    Arc::new(CacheInner {
        state: Mutex::new(CacheState {
            permanent_offline: TierStore::new(None, config.disk_dirs.permanent_offline),
            optional_stream: TierStore::new(
                Some(config.optional_stream_max_bytes),
                config.disk_dirs.optional_stream,
            ),
            mp4_seek: TierStore::new(Some(config.mp4_seek_max_bytes), config.disk_dirs.mp4_seek),
            hls_vod_seek: TierStore::new(
                Some(config.hls_vod_seek_max_bytes),
                config.disk_dirs.hls_vod_seek,
            ),
            active_mp4_session: None,
            hls_leases: HashMap::new(),
            hls_vod_state: HashMap::new(),
        }),
        hls_segment_max_bytes: config.hls_vod_segment_max_bytes,
        permanent_disk_dir,
        hls_disk_dir,
    })
}

fn release_hls_lease_inner(inner: &Arc<CacheInner>, session_prefix: &str) -> usize {
    let (purged_count, files) = {
        let mut state = inner.lock_state();
        match state.hls_leases.get_mut(session_prefix) {
            Some(count) if *count > 1 => {
                *count -= 1;
                return 0;
            }
            Some(_) => {
                state.hls_leases.remove(session_prefix);
                state.hls_vod_state.remove(session_prefix);
                state.hls_vod_seek.remove_prefix(session_prefix)
            }
            None => {
                state.hls_vod_state.remove(session_prefix);
                state.hls_vod_seek.remove_prefix(session_prefix)
            }
        }
    };
    remove_files(&files);
    purged_count
}

fn scoped_mp4_key(session_key: &str, key: &str) -> String {
    format!("{session_key}\0{key}")
}

fn hash_key(key: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(key.as_bytes());
    hex::encode(hasher.finalize())
}

fn push_paths(out: &mut Vec<PathBuf>, data_path: Option<PathBuf>, ct_path: Option<PathBuf>) {
    if let Some(p) = data_path {
        out.push(p);
    }
    if let Some(p) = ct_path {
        out.push(p);
    }
}

fn remove_files(paths: &[PathBuf]) {
    for path in paths {
        let _ = fs::remove_file(path);
    }
}

fn write_entry_files(
    data_path: Option<&Path>,
    ct_path: Option<&Path>,
    data: &[u8],
    content_type: Option<&str>,
) -> Result<(), ProxyError> {
    if let Some(path) = data_path {
        fs::write(path, data)?;
    }
    if let Some(path) = ct_path {
        if let Some(ct) = content_type {
            fs::write(path, ct.as_bytes())?;
        }
    }
    Ok(())
}

fn read_entry_from_disk(dir: &Path, key: &str) -> Option<CacheEntry> {
    let hash = hash_key(key);
    let data = fs::read(dir.join(format!("{hash}.bin"))).ok()?;
    let content_type = fs::read_to_string(dir.join(format!("{hash}.ct")))
        .ok()
        .filter(|s| !s.is_empty());
    Some(CacheEntry {
        data: Bytes::from(data),
        content_type,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn permanent_offline_never_evicts() {
        let cache = MediaCacheManager::new();
        for i in 0..5 {
            cache
                .put_permanent(
                    &format!("dl-{i}"),
                    Bytes::from(vec![i as u8; 1024]),
                    Some("video/mp4".to_owned()),
                )
                .unwrap();
        }
        assert_eq!(cache.tier_entry_count(CacheTier::PermanentOffline), 5);
        for i in 0..5 {
            assert!(cache
                .get(CacheTier::PermanentOffline, &format!("dl-{i}"), None)
                .is_some());
        }
    }

    #[test]
    fn optional_stream_respects_toggle_incognito_and_lru_budget() {
        let mut cfg = CacheConfig::default();
        cfg.optional_stream_max_bytes = 10;
        let cache = MediaCacheManager::with_config(cfg).unwrap();

        let off_opts = CacheWriteOptions {
            incognito: false,
            stream_cache_enabled: false,
            ..Default::default()
        };
        assert!(!cache
            .put(
                CacheTier::OptionalStream,
                "k1",
                Bytes::from_static(b"12345"),
                None,
                off_opts
            )
            .unwrap());

        let incog_opts = CacheWriteOptions {
            incognito: true,
            stream_cache_enabled: true,
            ..Default::default()
        };
        assert!(!cache
            .put(
                CacheTier::OptionalStream,
                "k1",
                Bytes::from_static(b"12345"),
                None,
                incog_opts
            )
            .unwrap());

        let on_opts = CacheWriteOptions {
            incognito: false,
            stream_cache_enabled: true,
            ..Default::default()
        };
        assert!(cache
            .put(
                CacheTier::OptionalStream,
                "a",
                Bytes::from_static(b"12345"),
                None,
                on_opts
            )
            .unwrap());
        assert!(cache
            .put(
                CacheTier::OptionalStream,
                "b",
                Bytes::from_static(b"67890"),
                None,
                on_opts
            )
            .unwrap());
        // Touch "a" so "b" is LRU.
        assert!(cache.get(CacheTier::OptionalStream, "a", None).is_some());
        assert!(cache
            .put(
                CacheTier::OptionalStream,
                "c",
                Bytes::from_static(b"abcde"),
                None,
                on_opts
            )
            .unwrap());
        assert!(cache.get(CacheTier::OptionalStream, "a", None).is_some());
        assert!(cache.get(CacheTier::OptionalStream, "b", None).is_none());
        assert!(cache.get(CacheTier::OptionalStream, "c", None).is_some());
    }

    #[test]
    fn mp4_seek_evicts_previous_session_on_switch() {
        let cache = MediaCacheManager::new();
        let opts_a = CacheWriteOptions {
            seek_cache_enabled: true,
            session_key: Some("session-A"),
            ..Default::default()
        };
        assert!(cache
            .put(
                CacheTier::Mp4Seek,
                "chunk-0",
                Bytes::from_static(b"aaaa"),
                None,
                opts_a
            )
            .unwrap());
        assert_eq!(cache.tier_entry_count(CacheTier::Mp4Seek), 1);

        let opts_b = CacheWriteOptions {
            seek_cache_enabled: true,
            session_key: Some("session-B"),
            ..Default::default()
        };
        assert!(cache
            .put(
                CacheTier::Mp4Seek,
                "chunk-0",
                Bytes::from_static(b"bbbb"),
                None,
                opts_b
            )
            .unwrap());
        assert_eq!(cache.tier_entry_count(CacheTier::Mp4Seek), 1);
        assert_eq!(
            cache
                .get(CacheTier::Mp4Seek, "chunk-0", Some("session-B"))
                .unwrap()
                .data
                .as_ref(),
            b"bbbb"
        );
        // Switching back to session-A evicts session-B and returns miss.
        assert!(cache
            .get(CacheTier::Mp4Seek, "chunk-0", Some("session-A"))
            .is_none());
        assert_eq!(cache.tier_entry_count(CacheTier::Mp4Seek), 0);
    }

    #[test]
    fn hls_vod_seek_enforces_endlist_segment_limit_and_lease_purge() {
        let mut cfg = CacheConfig::default();
        cfg.hls_vod_segment_max_bytes = 8;
        let cache = MediaCacheManager::with_config(cfg).unwrap();

        let prefix = "hls-s1|";
        let lease1 = cache.acquire_hls_lease(prefix);
        let lease2 = cache.acquire_hls_lease(prefix);
        assert_eq!(cache.active_hls_leases(prefix), 2);

        let opts = CacheWriteOptions {
            seek_cache_enabled: true,
            hls_session_prefix: Some(prefix),
            ..Default::default()
        };

        // Live playlist without #EXT-X-ENDLIST must never cache.
        assert!(!is_vod_hls_playlist("#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n"));
        assert!(!cache.record_hls_playlist("live|", "#EXTM3U\n#EXTINF:6.0,\nseg0.ts\n"));
        let live_opts = CacheWriteOptions {
            seek_cache_enabled: true,
            hls_session_prefix: Some("live|"),
            ..Default::default()
        };
        assert!(!cache
            .put(
                CacheTier::HlsVodSeek,
                "live|seg0.ts",
                Bytes::from_static(b"1234"),
                None,
                live_opts
            )
            .unwrap());

        // VOD playlist enables caching up to segment limit.
        assert!(cache.record_hls_playlist(prefix, "\u{feff}#EXTM3U\n#EXTINF:6.0,\n#EXT-X-ENDLIST\n"));
        assert!(cache
            .put(
                CacheTier::HlsVodSeek,
                "hls-s1|seg0.ts",
                Bytes::from_static(b"12345678"),
                None,
                opts
            )
            .unwrap());
        assert!(!cache
            .put(
                CacheTier::HlsVodSeek,
                "hls-s1|too-big.ts",
                Bytes::from_static(b"123456789"),
                None,
                opts
            )
            .unwrap());

        // Releasing first lease keeps cache alive.
        assert_eq!(lease1.release(), 0);
        assert!(cache
            .get(CacheTier::HlsVodSeek, "hls-s1|seg0.ts", None)
            .is_some());

        // Dropping final lease immediately purges the session prefix.
        drop(lease2);
        assert_eq!(cache.active_hls_leases(prefix), 0);
        assert!(cache
            .get(CacheTier::HlsVodSeek, "hls-s1|seg0.ts", None)
            .is_none());
    }
}
