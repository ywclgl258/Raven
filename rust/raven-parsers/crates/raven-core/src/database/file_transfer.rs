//! The host transaction supplies invalidation and serializes writers. One
//! conditional statement persists both the verified prefix and its status.
use super::live;
use crate::media::file_execution::{FileRun, Step};
use rusqlite::params;

impl FileRun {
    pub(crate) fn persist(&self, handle: i32, step: Step, now: i64) -> Option<bool> {
        let conn = live::connection(handle)?;
        let db = conn.lock().ok()?;
        if db.inner.is_autocommit() {
            return None;
        }
        let status = match step {
            Step::Queue => "QUEUED",
            Step::Complete => "COMPLETED",
            Step::Fetch | Step::Refill | Step::Invalid => "DOWNLOADING",
        };
        // A paused, deleted, completed or replaced item is never reclaimed by
        // delayed results. A retry deadline is checked against the original clock.
        let sql = "UPDATE download_items SET status=?1,
            storage_location=CASE WHEN ?1='COMPLETED' THEN ?2 ELSE storage_location END,
            local_path=CASE WHEN ?1='COMPLETED' THEN ?3 ELSE local_path END,
            progress_fraction=CASE WHEN ?13 THEN ?4*1.0/?5 ELSE progress_fraction END,
            completed_units=CASE WHEN ?13 THEN ?4 ELSE completed_units END,
            total_units=CASE WHEN ?13 THEN ?5 ELSE total_units END,
            downloaded_bytes=CASE WHEN ?13 THEN ?6 ELSE downloaded_bytes END,
            total_bytes=CASE WHEN ?13 THEN ?7 ELSE total_bytes END,
            error_category=NULL,error_message=NULL,retry_at_epoch_ms=NULL,updated_at=?8
            WHERE id=?9 AND kind=?10 AND created_at=?11 AND
            (status='DOWNLOADING' OR (?12 AND (status='QUEUED' OR
                (status='RETRY_WAIT' AND COALESCE(retry_at_epoch_ms,0)<=?8))))";
        let changed = db
            .inner
            .prepare_cached(sql)
            .ok()?
            .execute(params![
                status,
                self.storage,
                self.folder,
                self.done,
                self.total,
                self.bytes,
                self.expected,
                now,
                self.id,
                self.kind,
                self.created,
                self.first,
                step != Step::Queue || self.done > 0
            ])
            .ok()?;
        Some(changed == 1)
    }
}
