use std::collections::{BTreeMap, HashMap, HashSet};
use std::future::Future;

use serde::{Deserialize, Serialize};

use crate::error::DownloadError;
use crate::guard::DeletionGenerationGuard;
use crate::queue::DownloadMediaKind;
use crate::storage::{ensure_confined, StorageLayout, StorageLocation};

/// Milliseconds in one day (24h).
pub const DAY_MS: i64 = 86_400_000;

/// User-configured offline auto-cleanup rules matching v1 `OfflineAutoCleanup.kt`.
#[derive(Copy, Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct OfflineCleanupPolicy {
    /// Expire completed items whose `last_accessed_at_ms` is at least this many days old (e.g. 7, 14, 30).
    pub cleanup_days: Option<u32>,
    /// Keep only the newest `N` chapters per `(site_id, series_id)`.
    pub series_retention_max_chapters: Option<usize>,
    /// Immediately mark completed chapters with `is_read == true` for cleanup.
    pub auto_delete_read_chapters: bool,
}

/// Snapshot of one offline download evaluated by [`plan_cleanup_candidates`].
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct OfflineItemRecord {
    pub download_id: String,
    pub site_id: String,
    pub media_id: String,
    pub series_id: Option<String>,
    pub kind: DownloadMediaKind,
    pub source_root: StorageLocation,
    pub completed: bool,
    pub pinned_keep: bool,
    pub is_read: bool,
    pub last_accessed_at_ms: i64,
    pub updated_at_ms: i64,
    pub size_bytes: u64,
}

/// Rule that triggered inclusion of a [`CleanupCandidate`].
#[derive(Copy, Clone, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum CleanupReason {
    ExpiredByDays,
    SeriesRetentionLimit,
    ReadCompleted,
}

/// Deduplicated candidate produced by [`plan_cleanup_candidates`] for both preview and execution.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct CleanupCandidate {
    pub download_id: String,
    pub site_id: String,
    pub media_id: String,
    pub kind: DownloadMediaKind,
    pub source_root: StorageLocation,
    pub reasons: Vec<CleanupReason>,
    pub size_bytes: u64,
}

/// Outcome summary of [`execute_cleanup`].
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct CleanupReport {
    pub deleted_ids: Vec<String>,
    pub skipped_ids: Vec<String>,
    pub failed: Vec<(String, String)>,
    pub reclaimed_bytes: u64,
}

fn resolve_series_id<'a>(item: &'a OfflineItemRecord) -> Option<&'a str> {
    if let Some(series) = item.series_id.as_deref() {
        let trimmed = series.trim();
        if !trimmed.is_empty() {
            return Some(trimmed);
        }
    }
    if item.kind == DownloadMediaKind::Gallery {
        if let Some((prefix, _)) = item.media_id.split_once(':') {
            if !prefix.is_empty() {
                return Some(prefix);
            }
        }
    }
    None
}

fn push_reason(
    map: &mut BTreeMap<String, (i64, CleanupCandidate)>,
    item: &OfflineItemRecord,
    reason: CleanupReason,
) {
    let entry = map
        .entry(item.download_id.clone())
        .or_insert_with(|| {
            (
                item.updated_at_ms,
                CleanupCandidate {
                    download_id: item.download_id.clone(),
                    site_id: item.site_id.clone(),
                    media_id: item.media_id.clone(),
                    kind: item.kind,
                    source_root: item.source_root,
                    reasons: Vec::new(),
                    size_bytes: item.size_bytes,
                },
            )
        });
    if !entry.1.reasons.contains(&reason) {
        entry.1.reasons.push(reason);
    }
}

/// Shared single source of truth for offline cleanup preview and execution.
///
/// Rules:
/// - Only `completed == true` items are considered.
/// - Items with `pinned_keep == true` are **NEVER** emitted as candidates (though they still
///   occupy a chapter slot when computing `series_retention_max_chapters`, matching v1).
/// - Every candidate preserves its exact `source_root` so execution never deletes from the wrong
///   root after storage migration.
pub fn plan_cleanup_candidates(
    items: &[OfflineItemRecord],
    policy: &OfflineCleanupPolicy,
    now_ms: i64,
) -> Vec<CleanupCandidate> {
    let completed: Vec<&OfflineItemRecord> = items.iter().filter(|item| item.completed).collect();
    if completed.is_empty() {
        return Vec::new();
    }

    let mut combined: BTreeMap<String, (i64, CleanupCandidate)> = BTreeMap::new();

    // 1. Age-based expiration
    if let Some(days) = policy.cleanup_days {
        if days > 0 {
            let cutoff = now_ms.saturating_sub(i64::from(days).saturating_mul(DAY_MS));
            for item in &completed {
                if !item.pinned_keep && item.last_accessed_at_ms <= cutoff {
                    push_reason(&mut combined, item, CleanupReason::ExpiredByDays);
                }
            }
        }
    }

    // 2. Per-series chapter retention (keep newest N chapters per `(site_id, series_id)`)
    if let Some(keep_n) = policy.series_retention_max_chapters {
        if keep_n > 0 {
            let mut by_series: HashMap<(String, String), Vec<&OfflineItemRecord>> = HashMap::new();
            for item in &completed {
                if let Some(series_id) = resolve_series_id(item) {
                    by_series
                        .entry((item.site_id.clone(), series_id.to_owned()))
                        .or_default()
                        .push(item);
                }
            }
            for mut chapters in by_series.into_values() {
                if chapters.len() <= keep_n {
                    continue;
                }
                chapters.sort_by(|a, b| {
                    b.updated_at_ms
                        .cmp(&a.updated_at_ms)
                        .then_with(|| b.download_id.cmp(&a.download_id))
                });
                for excess in chapters.into_iter().skip(keep_n) {
                    if !excess.pinned_keep {
                        push_reason(&mut combined, excess, CleanupReason::SeriesRetentionLimit);
                    }
                }
            }
        }
    }

    // 3. Auto-delete read chapters immediately
    if policy.auto_delete_read_chapters {
        for item in &completed {
            if !item.pinned_keep && item.is_read {
                push_reason(&mut combined, item, CleanupReason::ReadCompleted);
            }
        }
    }

    let mut ordered: Vec<(i64, CleanupCandidate)> = combined.into_values().collect();
    ordered.sort_by(|(ts_a, cand_a), (ts_b, cand_b)| {
        ts_a.cmp(ts_b)
            .then_with(|| cand_a.download_id.cmp(&cand_b.download_id))
    });
    ordered.into_iter().map(|(_, cand)| cand).collect()
}

/// Executes cleanup deletions guarded by [`DeletionGenerationGuard`], skipping any item whose
/// `"{site_id}:{media_id}"` key is currently active (playing/open).
///
/// Always passes the full `&CleanupCandidate` (including its exact `source_root`) to `delete_fn`.
pub async fn execute_cleanup<F, Fut>(
    candidates: &[CleanupCandidate],
    guard: &DeletionGenerationGuard,
    active_media_keys: &HashSet<String>,
    mut delete_fn: F,
) -> CleanupReport
where
    F: FnMut(&CleanupCandidate) -> Fut,
    Fut: Future<Output = Result<(), DownloadError>>,
{
    let mut report = CleanupReport::default();
    for candidate in candidates {
        let key = format!("{}:{}", candidate.site_id, candidate.media_id);
        if active_media_keys.contains(&key) {
            report.skipped_ids.push(candidate.download_id.clone());
            continue;
        }
        let _removal = guard.begin_removal(&candidate.download_id);
        match delete_fn(candidate).await {
            Ok(()) => {
                report.deleted_ids.push(candidate.download_id.clone());
                report.reclaimed_bytes = report.reclaimed_bytes.saturating_add(candidate.size_bytes);
            }
            Err(err) => {
                report
                    .failed
                    .push((candidate.download_id.clone(), err.to_string()));
            }
        }
    }
    report
}

/// Deletes files belonging to `candidate` strictly inside the layout matching
/// `candidate.source_root`.
pub fn remove_candidate_files(
    private: &StorageLayout,
    shared: &StorageLayout,
    candidate: &CleanupCandidate,
) -> Result<(), DownloadError> {
    let layout = match candidate.source_root {
        StorageLocation::Private => private,
        StorageLocation::Shared => shared,
    };
    if !layout.root.exists() {
        return Ok(());
    }

    match candidate.kind {
        DownloadMediaKind::Gallery => {
            let item_dir = layout.gallery_item_dir(&candidate.site_id, &candidate.media_id);
            remove_confined_dir(&layout.root, &item_dir)?;
            let sidecar = layout.gallery_sidecar_path(&candidate.site_id, &candidate.media_id);
            remove_confined_file(&layout.root, &sidecar)?;
        }
        DownloadMediaKind::Audio => {
            let item_dir = layout.audio_item_dir(&candidate.site_id, &candidate.media_id);
            remove_confined_dir(&layout.root, &item_dir)?;
        }
        DownloadMediaKind::Novel => {
            let item_dir = layout.novel_item_dir(&candidate.site_id, &candidate.media_id);
            remove_confined_dir(&layout.root, &item_dir)?;
        }
        DownloadMediaKind::Video => {
            let quality = parse_video_quality(&candidate.download_id).unwrap_or_default();
            let sidecar =
                layout.video_sidecar_path(&candidate.site_id, &candidate.media_id, quality);
            remove_confined_file(&layout.root, &sidecar)?;
        }
    }
    Ok(())
}

fn parse_video_quality(download_id: &str) -> Option<&str> {
    let (_, rest) = download_id.split_once(':')?;
    let (_, quality) = rest.rsplit_once(':')?;
    if quality.is_empty() {
        None
    } else {
        Some(quality)
    }
}

fn remove_confined_dir(root: &std::path::Path, dir: &std::path::Path) -> Result<(), DownloadError> {
    if !dir.exists() {
        return Ok(());
    }
    ensure_confined(root, dir)?;
    std::fs::remove_dir_all(dir)?;
    Ok(())
}

fn remove_confined_file(
    root: &std::path::Path,
    file: &std::path::Path,
) -> Result<(), DownloadError> {
    if !file.exists() {
        return Ok(());
    }
    ensure_confined(root, file)?;
    std::fs::remove_file(file)?;
    Ok(())
}
