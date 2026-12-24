//! Synchronous orchestration on the calling Android looper. No Java references
//! cross a thread or survive the call. A failed setup transitions to teardown.
//! Cleanup runs to completion; the bridge rethrows the original platform failure.
use super::video_download::{active, COMPLETED, FAILED};
use crate::{put_int, wire::Reader};
use jni::{
    objects::{JObject, JValue},
    sys::{jboolean, jint},
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};

// No title, URL, raw identifier or error message enters the notification policy.
pub(super) fn notification(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let private = super::flag(r)?;
    let disguised = super::flag(r)?;
    let blocked = super::flag(r)?;
    let indeterminate = super::flag(r)?;
    let count = r.int()?;
    let progress = r.int()?;
    let max = r.int()?;
    let hash = r.int()?;
    let redacted = private || disguised;
    let hide_progress = redacted || blocked || indeterminate || max <= 0;
    let mut out = Vec::with_capacity(24);
    put_int(&mut out, i32::from(redacted));
    put_int(&mut out, i32::from(count > 0 && !blocked));
    put_int(&mut out, if !redacted && count > 1 { count } else { 0 });
    put_int(
        &mut out,
        if hide_progress {
            0
        } else {
            progress.clamp(0, max)
        },
    );
    put_int(&mut out, if hide_progress { 0 } else { max });
    put_int(&mut out, 10_000 + (hash & i32::MAX) % 100_000);
    Some(out)
}

// NativeMediaCommands V1. Append only. The bridge validates every effect.
#[repr(i32)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Effect {
    CancelSettings = 0,
    CancelProgress = 1,
    CancelCheckpoint = 2,
    ClearRevoke = 3,
    RemoveListener = 4,
    Checkpoint = 5,
    ClearRequest = 6,
    RemoveSession = 7,
    AddSession = 8,
    AddListener = 9,
    PublishRequest = 10,
    TrackProgress = 11,
    ObserveSettings = 12,
    LostPrevious = 13,
    LostPending = 14,
    CancelScope = 15,
    ClearListener = 16,
    StopService = 17,
    CancelObserver = 18,
    StartForeground = 19,
    StartProgress = 20,
    AcquireWake = 21,
    ReleaseWake = 22,
    StartPump = 23,
    ClearPump = 24,
    CancelPump = 25,
    PauseAll = 26,
    PauseTimeout = 27,
    StopForeground = 28,
    StopLatest = 29,
    MarkRunning = 30,
    MarkStopping = 31,
    AckRequest = 32,
    AckQueue = 33,
    Poll = 34,
    ClearSnapshot = 35,
    OnFailed = 36,
    ClearRetry = 37,
    NotifyComplete = 38,
    Project = 39,
    Signal = 40,
    Forget = 41,
    OnRemoved = 42,
    Schedule = 43,
    AdoptWaiting = 44,
    ProjectAll = 45,
    SetActivity = 46,
    EnableControls = 47,
    DisableVideo = 48,
    SetWake = 49,
    StartService = 50,
    RestoreControls = 51,
    ClearMetadata = 52,
    ClearActivity = 53,
    RestoreVideo = 54,
    Restored = 55,
    ClearWake = 56,
    ReleaseSession = 57,
    ClearPlayer = 58,
    StopHandoff = 59,
    ReserveImport = 60,
    WaitForTurn = 61,
    ClearImport = 62,
    ReserveSlot = 63,
    ReleaseSlot = 64,
    ClearSlot = 65,
    AllowDispatch = 66,
    RefreshStream = 67,
    NotifyFailure = 68,
    AllowRetry = 69,
    DiscardSpans = 70,
}
use Effect::*;

mod event {
    pub(super) const VIDEO_ATTACH: i32 = 0;
    pub(super) const VIDEO_STOP: i32 = 1;
    pub(super) const VIDEO_REVOKE: i32 = 2;
    pub(super) const VIDEO_DESTROY: i32 = 3;
    pub(super) const AUDIO_ATTACH: i32 = 4;
    pub(super) const AUDIO_STOP: i32 = 5;
    pub(super) const AUDIO_DESTROY: i32 = 6;
    pub(super) const GALLERY_CREATE: i32 = 7;
    pub(super) const GALLERY_START: i32 = 8;
    pub(super) const GALLERY_DRAIN: i32 = 9;
    pub(super) const GALLERY_PAUSE: i32 = 10;
    pub(super) const GALLERY_TIMEOUT: i32 = 11;
    pub(super) const GALLERY_DESTROY: i32 = 12;
    pub(super) const DOWNLOAD_CHANGED: i32 = 13;
    pub(super) const DOWNLOAD_REMOVED: i32 = 14;
    pub(super) const DOWNLOAD_INIT: i32 = 15;
    pub(super) const DOWNLOAD_PAUSED: i32 = 16;
    pub(super) const DOWNLOAD_REQUIREMENTS: i32 = 17;
    pub(super) const VIDEO_TIMEOUT: i32 = 18;
    pub(super) const VIDEO_PAUSED: i32 = 19;
    pub(super) const HANDOFF: i32 = 20;
    pub(super) const RESTORE: i32 = 21;
    pub(super) const RELEASE: i32 = 22;
    pub(super) const IMPORT_DOWNLOAD: i32 = 23;
    pub(super) const RESERVE_DOWNLOAD: i32 = 24;
    pub(super) const ACKNOWLEDGE_DOWNLOAD: i32 = 25;
    pub(super) const FORGET_DOWNLOAD: i32 = 26;
    pub(super) const RECHECK_QUEUE: i32 = 27;
    pub(super) const AUTO_REFRESH: i32 = 28;
    pub(super) const MANUAL_RETRY: i32 = 29;
    pub(super) const PROJECTED: i32 = 30;
}

const DETACH: &[Effect] = &[
    CancelSettings,
    CancelProgress,
    CancelCheckpoint,
    ClearRevoke,
    RemoveListener,
    Checkpoint,
    ClearRequest,
    RemoveSession,
];
struct Driver<F>(F);

impl<F: FnMut(Effect) -> bool> Driver<F> {
    fn setup(&mut self, steps: &[Effect]) -> bool {
        steps.iter().all(|&effect| (self.0)(effect))
    }

    fn cleanup(&mut self, steps: &[Effect]) -> bool {
        let mut ok = true;
        for &effect in steps {
            ok &= (self.0)(effect);
        }
        ok
    }

    fn restore(&mut self) {
        self.cleanup(&[RestoreControls, ClearMetadata, ClearActivity]);
        self.setup(&[RestoreVideo, Restored]);
        self.cleanup(&[ClearWake]);
    }

    fn run(&mut self, event: i32, state: i32) -> bool {
        match event {
            event::VIDEO_ATTACH => {
                if self.cleanup(DETACH) {
                    if self.setup(&[
                        AddSession,
                        AddListener,
                        PublishRequest,
                        TrackProgress,
                        ObserveSettings,
                    ]) {
                        return true;
                    }
                    self.cleanup(DETACH);
                }
                self.cleanup(&[LostPending, StopService]);
            }
            event::VIDEO_STOP => {
                self.cleanup(DETACH);
                self.cleanup(&[LostPrevious, LostPending, StopService]);
            }
            event::VIDEO_REVOKE => {
                self.cleanup(DETACH);
                self.cleanup(&[StopService]);
            }
            event::VIDEO_DESTROY => {
                self.cleanup(DETACH);
                self.cleanup(&[CancelScope, ClearListener, LostPrevious]);
            }
            event::AUDIO_ATTACH => {
                if !self.setup(&[RemoveSession, AddSession]) {
                    self.cleanup(&[RemoveSession, StopService]);
                }
            }
            event::AUDIO_STOP => {
                self.cleanup(&[RemoveSession, StopService]);
            }
            event::AUDIO_DESTROY => {
                self.cleanup(&[CancelObserver, RemoveSession, CancelScope, ClearListener]);
            }
            // Start flags: bit 0 = progress observer running, bit 1 = pump running.
            event::GALLERY_CREATE | event::GALLERY_START if (0..=3).contains(&state) => {
                let started = self.setup(&[MarkRunning, StartForeground])
                    && (state & 1 != 0 || self.setup(&[StartProgress]))
                    && if event == event::GALLERY_CREATE {
                        self.setup(&[AcquireWake])
                    } else {
                        state & 2 != 0 || self.setup(&[StartPump])
                    };
                if !started {
                    self.cleanup(&[
                        MarkStopping,
                        CancelPump,
                        CancelProgress,
                        ReleaseWake,
                        StopForeground,
                        StopService,
                    ]);
                }
            }
            // Drain flags: stopping, still queued, runnable. The queue may
            // have received a second start while the previous job finished.
            event::GALLERY_DRAIN if (0..=7).contains(&state) => {
                self.cleanup(&[ClearPump]);
                if state == 6 && self.setup(&[StartPump]) {
                    return true;
                }
                self.cleanup(&[MarkStopping, CancelProgress, StopForeground, StopLatest]);
            }
            event::GALLERY_PAUSE => {
                self.cleanup(&[
                    MarkStopping,
                    CancelProgress,
                    CancelPump,
                    PauseAll,
                    StopForeground,
                    StopLatest,
                ]);
            }
            event::GALLERY_TIMEOUT => {
                self.cleanup(&[
                    MarkStopping,
                    PauseTimeout,
                    CancelScope,
                    StopForeground,
                    StopService,
                ]);
            }
            event::GALLERY_DESTROY => {
                self.cleanup(&[MarkStopping, CancelScope, ReleaseWake]);
            }
            event::DOWNLOAD_CHANGED => {
                if !self.setup(&[
                    AckRequest,
                    AckQueue,
                    if active(state) { Poll } else { ClearSnapshot },
                ]) {
                    return true;
                }
                let handled = match state {
                    FAILED => self.setup(&[OnFailed]),
                    COMPLETED => self.setup(&[ClearRetry, NotifyComplete]),
                    _ => true,
                };
                if handled {
                    self.setup(&[Project, Signal]);
                }
            }
            event::DOWNLOAD_REMOVED => {
                self.cleanup(&[
                    AckRequest,
                    ClearSnapshot,
                    Forget,
                    OnRemoved,
                    Signal,
                    Schedule,
                ]);
            }
            event::DOWNLOAD_INIT => {
                if self.setup(&[AdoptWaiting, Signal, ProjectAll]) && state != 0 {
                    self.setup(&[Poll]);
                }
            }
            event::DOWNLOAD_PAUSED | event::DOWNLOAD_REQUIREMENTS => {
                if state == 0 {
                    self.setup(&[Schedule]);
                }
            }
            event::VIDEO_TIMEOUT => {
                self.cleanup(&[PauseTimeout, StopService]);
            }
            event::VIDEO_PAUSED => {
                if state == 0 {
                    self.cleanup(&[StopLatest]);
                }
            }
            event::HANDOFF => {
                if !self.setup(&[
                    SetActivity,
                    EnableControls,
                    DisableVideo,
                    SetWake,
                    StartService,
                    PublishRequest,
                ]) {
                    self.restore();
                }
            }
            event::RESTORE => {
                self.restore();
            }
            event::RELEASE => {
                self.cleanup(&[StopHandoff, ReleaseSession, ClearPlayer]);
            }
            event::IMPORT_DOWNLOAD => {
                if state == super::video_download::QUEUED
                    && !self.setup(&[ReserveImport, WaitForTurn])
                {
                    self.cleanup(&[ClearImport]);
                }
            }
            event::RESERVE_DOWNLOAD => {
                if !self.setup(&[ReserveSlot, ReleaseSlot]) {
                    self.cleanup(&[ClearSlot]);
                }
            }
            event::ACKNOWLEDGE_DOWNLOAD => {
                if state != super::video_download::STOPPED {
                    self.cleanup(&[ClearSlot]);
                }
                if state != super::video_download::QUEUED {
                    self.cleanup(&[ClearImport]);
                }
            }
            event::FORGET_DOWNLOAD => {
                self.cleanup(&[ClearSlot, ClearImport]);
            }
            // Snapshot bits: initialized, paused, importing, unmet requirements, storage writable.
            event::RECHECK_QUEUE if (0..=31).contains(&state) => {
                if state == 17 {
                    self.setup(&[AllowDispatch]);
                }
            }
            // Removal and pending refresh suppress duplicate failure callbacks.
            event::AUTO_REFRESH if (0..=7).contains(&state) => {
                if state & 3 == 0 {
                    self.setup(&[if state & 4 == 0 {
                        RefreshStream
                    } else {
                        NotifyFailure
                    }]);
                }
            }
            event::MANUAL_RETRY => {
                if matches!(state, -1 | FAILED | COMPLETED) {
                    self.setup(&[AllowRetry]);
                    if state == COMPLETED {
                        self.setup(&[DiscardSpans]);
                    }
                }
            }
            event::PROJECTED => {
                self.setup(&[Schedule]);
            }
            _ => return false,
        }
        true
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_media_NativeMediaCommands_executeV1(
    mut env: JNIEnv,
    bridge: JObject,
    event: jint,
    state: jint,
) -> jboolean {
    let accepted = catch_unwind(AssertUnwindSafe(|| {
        // A JVM/linkage exception must cross JNI untouched. Callback-reported
        // platform failures, in contrast, still allow compensating calls.
        let mut jni_failed = false;
        let accepted = Driver(|effect: Effect| {
            if jni_failed {
                return false;
            }
            match env
                .call_method(
                    &bridge,
                    "applyEffect",
                    "(I)Z",
                    &[JValue::Int(effect as jint)],
                )
                .and_then(|v| v.z())
            {
                Ok(ok) => ok,
                Err(_) => {
                    jni_failed = true;
                    false
                }
            }
        })
        .run(event, state);
        accepted && !jni_failed
    }))
    .unwrap_or(false);
    #[cfg(feature = "device-metrics")]
    crate::device_metrics::record(723, accepted);
    jboolean::from(accepted)
}

#[cfg(test)]
mod tests {
    use super::*;
    use event::*;

    #[test]
    fn replacement_detaches_before_registration_and_teardown_checkpoints_once() {
        let detach = [
            CancelSettings,
            CancelProgress,
            CancelCheckpoint,
            ClearRevoke,
            RemoveListener,
            Checkpoint,
            ClearRequest,
            RemoveSession,
        ];
        let attach = trace(VIDEO_ATTACH, 0, None);
        assert_eq!(
            attach.strip_prefix(&detach[..]).unwrap(),
            [
                AddSession,
                AddListener,
                PublishRequest,
                TrackProgress,
                ObserveSettings
            ]
        );
        let destroy = trace(VIDEO_DESTROY, 0, Some(RemoveListener));
        assert_eq!(
            destroy.strip_prefix(&detach[..]).unwrap(),
            [CancelScope, ClearListener, LostPrevious]
        );
        assert_eq!(trace(AUDIO_ATTACH, 0, None), [RemoveSession, AddSession]);
        assert_eq!(
            trace(AUDIO_DESTROY, 0, Some(RemoveSession)),
            [CancelObserver, RemoveSession, CancelScope, ClearListener]
        );
        let failed = trace(VIDEO_ATTACH, 0, Some(RemoveSession));
        assert_eq!(
            failed.strip_prefix(&detach[..]).unwrap(),
            [LostPending, StopService]
        );
    }

    #[test]
    fn background_handoff_and_return_only_change_controls_video_and_service_state() {
        assert_eq!(
            trace(HANDOFF, 0, None),
            [
                SetActivity,
                EnableControls,
                DisableVideo,
                SetWake,
                StartService,
                PublishRequest
            ]
        );
        assert_eq!(
            trace(RESTORE, 0, None),
            [
                RestoreControls,
                ClearMetadata,
                ClearActivity,
                RestoreVideo,
                Restored,
                ClearWake
            ]
        );
        assert!(trace(HANDOFF, 0, Some(PublishRequest)).ends_with(&trace(RESTORE, 0, None)));
        assert!(trace(VIDEO_PAUSED, 1, None).is_empty());
        assert_eq!(trace(VIDEO_PAUSED, 0, None), [StopLatest]);
    }

    #[test]
    fn sensitive_or_disguised_notifications_cannot_expose_counts_or_progress() {
        for private in [0i32, 1] {
            for disguised in [0, 1] {
                for blocked in [0, 1] {
                    let fields = [private, disguised, blocked, 0, 7, 105, 100, i32::MIN];
                    let bytes: Vec<_> = fields.into_iter().flat_map(i32::to_be_bytes).collect();
                    let out = crate::media::run(725, &bytes).unwrap();
                    let mut response = Reader(&out);
                    let hidden = private != 0 || disguised != 0;
                    let progress = if hidden || blocked != 0 { 0 } else { 100 };
                    assert_eq!(response.int(), Some(i32::from(hidden)));
                    assert_eq!(response.int(), Some(1 - blocked));
                    assert_eq!(response.int(), Some(if hidden { 0 } else { 7 }));
                    assert_eq!(response.int(), Some(progress));
                    assert_eq!(response.int(), Some(progress));
                    assert_eq!(response.int(), Some(10_000));
                    assert!(response.finish().is_some());
                }
            }
        }
    }

    fn trace(event: i32, state: i32, failure: Option<Effect>) -> Vec<Effect> {
        let mut steps = Vec::new();
        assert!(Driver(|effect| {
            steps.push(effect);
            failure != Some(effect)
        })
        .run(event, state));
        steps
    }

    #[test]
    fn handoff_failure_restores_every_resource_before_rethrow() {
        for effect in [
            SetActivity,
            EnableControls,
            DisableVideo,
            SetWake,
            StartService,
        ] {
            let steps = trace(HANDOFF, 0, Some(effect));
            assert!(!steps.contains(&PublishRequest));
            assert!(steps.ends_with(&trace(RESTORE, 0, None)));
        }
        assert_eq!(
            trace(RESTORE, 0, Some(RestoreVideo)),
            [
                RestoreControls,
                ClearMetadata,
                ClearActivity,
                RestoreVideo,
                ClearWake
            ]
        );
        assert_eq!(
            trace(RELEASE, 0, Some(StopHandoff)),
            [StopHandoff, ReleaseSession, ClearPlayer]
        );
    }

    #[test]
    fn failed_attachment_unwinds_listener_and_session_and_never_publishes() {
        let steps = trace(VIDEO_ATTACH, 0, Some(AddListener));
        assert!(!steps.contains(&PublishRequest));
        assert!(steps.ends_with(&[ClearRequest, RemoveSession, LostPending, StopService]));
        let destroy = trace(VIDEO_DESTROY, 0, Some(Checkpoint));
        assert!(destroy.ends_with(&[RemoveSession, CancelScope, ClearListener, LostPrevious]));
        assert_eq!(
            trace(AUDIO_ATTACH, 0, Some(AddSession)),
            [RemoveSession, AddSession, RemoveSession, StopService]
        );
    }

    #[test]
    fn only_runnable_nonstopping_gallery_pumps_restart() {
        for flags in 0..=7 {
            let commands = trace(GALLERY_DRAIN, flags, None);
            assert_eq!(commands.contains(&StartPump), flags == 6);
            assert_eq!(commands.contains(&StopLatest), flags != 6);
        }
        assert_eq!(
            trace(GALLERY_START, 3, None),
            [MarkRunning, StartForeground]
        );
        assert!(trace(GALLERY_TIMEOUT, 0, Some(PauseTimeout)).ends_with(&[
            CancelScope,
            StopForeground,
            StopService
        ]));
        assert!(!Driver(|_| panic!("unexpected effect")).run(GALLERY_START, 4));
        assert!(!Driver(|_| panic!("unexpected effect")).run(-1, 0));
    }

    #[test]
    fn transfer_callbacks_preserve_projection_and_queue_order() {
        assert_eq!(
            trace(DOWNLOAD_CHANGED, COMPLETED, None),
            [
                AckRequest,
                AckQueue,
                ClearSnapshot,
                ClearRetry,
                NotifyComplete,
                Project,
                Signal
            ]
        );
        assert_eq!(
            trace(DOWNLOAD_CHANGED, FAILED, None),
            [
                AckRequest,
                AckQueue,
                ClearSnapshot,
                OnFailed,
                Project,
                Signal
            ]
        );
        assert_eq!(
            trace(DOWNLOAD_REMOVED, 0, None),
            [
                AckRequest,
                ClearSnapshot,
                Forget,
                OnRemoved,
                Signal,
                Schedule
            ]
        );
        assert!(trace(DOWNLOAD_REQUIREMENTS, 4, None).is_empty());
        assert_eq!(trace(DOWNLOAD_PAUSED, 0, None), [Schedule]);
    }

    #[test]
    fn slot_reservations_rollback_and_duplicate_refresh_is_suppressed() {
        assert_eq!(
            trace(IMPORT_DOWNLOAD, 0, Some(WaitForTurn)),
            [ReserveImport, WaitForTurn, ClearImport]
        );
        assert_eq!(
            trace(RESERVE_DOWNLOAD, 0, Some(ReleaseSlot)),
            [ReserveSlot, ReleaseSlot, ClearSlot]
        );
        assert_eq!(trace(ACKNOWLEDGE_DOWNLOAD, 1, None), [ClearImport]);
        assert_eq!(
            trace(ACKNOWLEDGE_DOWNLOAD, -1, None),
            [ClearSlot, ClearImport]
        );
        for state in 0..=31 {
            assert_eq!(
                trace(RECHECK_QUEUE, state, None).contains(&AllowDispatch),
                state == 17
            );
        }
        for state in 0..=7 {
            let steps = trace(AUTO_REFRESH, state, None);
            assert_eq!(steps.contains(&RefreshStream), state == 0);
            assert_eq!(steps.contains(&NotifyFailure), state == 4);
        }
        assert_eq!(
            trace(MANUAL_RETRY, COMPLETED, None),
            [AllowRetry, DiscardSpans]
        );
        assert_eq!(trace(MANUAL_RETRY, FAILED, None), [AllowRetry]);
        assert!(trace(MANUAL_RETRY, 2, None).is_empty());
    }
}
