//! Native scheduling for private files. A watch belongs to one platform consumer.
//! SQLite stays authoritative across process death; notifications only wake a new read.
use super::{invalid, now_epoch_ms, pending, CoreFfiError, FfiAudioJob, RavenCoreEngine};
use raven_db::{DbInvalidationEvent, DbTable, RavenDb};
use std::{
    collections::{HashMap, HashSet},
    sync::Arc,
    time::Duration,
};
use tokio::{
    sync::{broadcast, mpsc, Mutex},
    time::{timeout, Instant},
};

#[derive(Debug, uniffi::Enum)]
pub enum FfiFileWakeup {
    Complete,
    Retry,
    Run { job: FfiAudioJob },
}

fn jobs(db: &RavenDb, id: Option<&str>, now: i64) -> Result<Vec<FfiAudioJob>, CoreFfiError> {
    let mut jobs: Vec<_> = db
        .pending_file_items(id)?
        .into_iter()
        .filter_map(|row| {
            let delay_ms = pending(&row, now)?;
            Some(FfiAudioJob {
                id: row.id,
                site_id: row.site_id,
                delay_ms,
                created_at: row.created_at,
            })
        })
        .collect();
    // Stable order preserves priority, age and id from SQLite for equally due jobs.
    jobs.sort_by_key(|j| j.delay_ms);
    Ok(jobs)
}

#[uniffi::export]
impl RavenCoreEngine {
    pub fn pending_audio_downloads(&self) -> Result<Vec<FfiAudioJob>, CoreFfiError> {
        self.coordinator()?;
        jobs(&self.db, None, now_epoch_ms())
    }

    pub fn file_wakeup(&self, id: String) -> Result<FfiFileWakeup, CoreFfiError> {
        self.coordinator()?;
        Ok(match jobs(&self.db, Some(&id), now_epoch_ms())?.pop() {
            None => FfiFileWakeup::Complete,
            Some(job) if job.delay_ms > 0 => FfiFileWakeup::Retry,
            Some(job) => FfiFileWakeup::Run { job },
        })
    }

    pub fn watch_file_queue(&self) -> Result<Arc<FfiFileQueue>, CoreFfiError> {
        self.coordinator()?;
        Ok(Arc::new(FfiFileQueue::new(self.db.clone())))
    }
}

#[derive(uniffi::Object)]
pub struct FfiFileQueue {
    db: Arc<RavenDb>,
    state: Mutex<Watch>,
    finished: mpsc::UnboundedSender<String>,
}

type Generation = (String, i64);

struct Watch {
    changes: broadcast::Receiver<DbInvalidationEvent>,
    scheduled: HashSet<String>,
    finished: mpsc::UnboundedReceiver<String>,
    last: Option<Generation>,
    blocked_until: HashMap<Generation, Instant>,
}

impl Watch {
    async fn changed(
        changes: &mut broadcast::Receiver<DbInvalidationEvent>,
    ) -> Result<(), CoreFfiError> {
        loop {
            match changes.recv().await {
                Ok(event)
                    if event.tables.iter().any(|t| {
                        matches!(
                            t,
                            DbTable::DownloadItems
                                | DbTable::AppSettings
                                | DbTable::LibrarySearchFts
                                | DbTable::Shelves
                                | DbTable::ShelfItems
                        )
                    }) =>
                {
                    break
                }
                Ok(_) => continue,
                Err(broadcast::error::RecvError::Lagged(_)) => break,
                Err(broadcast::error::RecvError::Closed) => return Err(invalid()),
            }
        }
        // Queued events all precede the next SQLite snapshot. Subscribe at the
        // tail now, so progress bursts cost a single read without losing a commit.
        *changes = changes.resubscribe();
        Ok(())
    }
}

impl FfiFileQueue {
    fn new(db: Arc<RavenDb>) -> Self {
        // Subscribe before the first snapshot so a commit during a platform call is retained.
        let changes = db.subscribe();
        let (finished, acknowledgements) = mpsc::unbounded_channel();
        Self {
            db,
            finished,
            state: Mutex::new(Watch {
                changes,
                scheduled: HashSet::new(),
                finished: acknowledgements,
                last: None,
                blocked_until: HashMap::new(),
            }),
        }
    }
}

#[uniffi::export(async_runtime = "tokio")]
impl FfiFileQueue {
    /// WorkManager KEEP can reuse an existing request. Keep its unique name
    /// reserved until the OS confirms no unfinished request still owns it.
    pub fn file_schedule_finished(&self, id: String) -> Result<(), CoreFfiError> {
        self.finished.send(id).map_err(|_| invalid())
    }

    pub async fn next_file_schedule(&self) -> Result<Vec<FfiAudioJob>, CoreFfiError> {
        let mut state = self.state.lock().await;
        let Watch {
            changes,
            scheduled,
            finished,
            ..
        } = &mut *state;
        loop {
            while let Ok(id) = finished.try_recv() {
                scheduled.remove(&id);
            }
            let mut ready = jobs(&self.db, None, now_epoch_ms())?;
            ready.retain(|job| scheduled.insert(job.id.clone()));
            if !ready.is_empty() {
                return Ok(ready);
            }
            // A worker may have observed PAUSED and exited while two DB commits
            // coalesced into an unchanged QUEUED snapshot. Its terminal event
            // must force a fresh read even when no further commit arrives.
            tokio::select! {
                result = Watch::changed(changes) => result?,
                id = finished.recv() => { scheduled.remove(&id.ok_or_else(invalid)?); },
            }
        }
    }

    /// Desktop has no OS scheduler. Wait natively until a file is ready or the DB changes.
    pub async fn next_ready_file(&self) -> Result<FfiAudioJob, CoreFfiError> {
        let mut state = self.state.lock().await;
        // The last attempt may have found a lock owned by another process. Throttle
        // just that generation, leaving unrelated ready jobs free to run.
        if let Some(key) = state.last.take() {
            state
                .blocked_until
                .insert(key, Instant::now() + Duration::from_secs(1));
        }
        loop {
            let now = Instant::now();
            state.blocked_until.retain(|_, expiry| *expiry > now);
            let mut wait = None;
            for job in jobs(&self.db, None, now_epoch_ms())? {
                let key = (job.id.clone(), job.created_at);
                let hold = state
                    .blocked_until
                    .get(&key)
                    .map(|expiry| expiry.saturating_duration_since(now))
                    .unwrap_or_default();
                let delay = hold.max(Duration::from_millis(job.delay_ms as u64));
                if delay.is_zero() {
                    state.last = Some(key);
                    return Ok(job);
                }
                wait = Some(wait.map_or(delay, |d: Duration| d.min(delay)));
            }
            match wait {
                None => Watch::changed(&mut state.changes).await?,
                Some(delay) => {
                    // Re-read wall-clock deadlines after large clock changes.
                    if let Ok(result) = timeout(
                        delay.min(Duration::from_secs(60)),
                        Watch::changed(&mut state.changes),
                    )
                    .await
                    {
                        result?;
                    }
                }
            }
        }
    }
}
