//! Playback lifecycle and background scheduling. Android retains platform handles.
use super::flag;
use crate::{put_int, put_text, wire::Reader};

const IDLE: i32 = 1;
const BUFFERING: i32 = 2;
const READY: i32 = 3;
const ENDED: i32 = 4;

pub(super) fn decide(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let command = match r.int()? {
        0 => {
            let status = r.int()?;
            let ready = flag(r)?;
            let has_media = flag(r)?;
            let active = flag(r)?;
            let offline = flag(r)?;
            if !ready || !has_media || !matches!(status, BUFFERING | READY) {
                "REJECT"
            } else if active {
                "RETAIN"
            } else if offline {
                "START_LOCAL"
            } else {
                "START_NETWORK"
            }
        }
        1 => {
            let pending = flag(r)?;
            let same = flag(r)?;
            let status = r.int()?;
            if !pending || matches!(status, IDLE | ENDED) {
                "STOP"
            } else if same {
                "IGNORE"
            } else {
                "ATTACH"
            }
        }
        2 => {
            if matches!(r.int()?, IDLE | ENDED) {
                "STOP"
            } else {
                "IGNORE"
            }
        }
        3 => {
            let current = flag(r)?;
            let enabled = flag(r)?;
            if !current {
                "IGNORE"
            } else if enabled {
                "PRESENT"
            } else {
                "STOP"
            }
        }
        4 => {
            let current = flag(r)?;
            let playing = flag(r)?;
            if current && playing {
                "POLL"
            } else {
                "IGNORE"
            }
        }
        5 => {
            let current = flag(r)?;
            let ready = flag(r)?;
            if current && !ready {
                "CHECKPOINT"
            } else {
                "IGNORE"
            }
        }
        // Audio keeps playing on task removal, unlike a video handoff.
        6 => {
            if flag(r)? {
                "IGNORE"
            } else {
                "STOP"
            }
        }
        7 => {
            let present = flag(r)?;
            let same = flag(r)?;
            if !present {
                "REJECT"
            } else if same {
                "RETAIN"
            } else {
                "ATTACH"
            }
        }
        _ => return None,
    };
    let mut out = Vec::new();
    put_text(&mut out, command);
    if command == "POLL" {
        out.extend(5_000_i64.to_be_bytes());
    }
    Some(out)
}

pub(super) fn schedule(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match r.text()? {
        command @ ("WAKEUP" | "PERIODIC") => {
            let periodic = command == "PERIODIC";
            let interval = if periodic {
                12 * 60 * 60 * 1_000
            } else {
                // Leave room for WorkManager to add wall time to the initial delay.
                r.long()?.clamp(1_000, i64::MAX / 2)
            };
            out.extend(interval.to_be_bytes());
            put_text(&mut out, "CONNECTED");
            put_int(&mut out, i32::from(periodic)); // battery not low
            put_text(&mut out, "EXPONENTIAL");
            out.extend(30_000_i64.to_be_bytes());
            put_text(&mut out, if periodic { "UPDATE" } else { "REPLACE" });
        }
        "RESUMED" => put_int(&mut out, i32::from(!flag(r)?)),
        "MAINTENANCE" => {
            let settings = flag(r)?;
            let incognito = flag(r)?;
            let subscriptions = flag(r)?;
            let online = settings && !incognito;
            put_int(&mut out, i32::from(online && subscriptions));
            put_int(&mut out, i32::from(online));
            put_int(&mut out, 1); // Always run local cleanup.
            put_int(&mut out, 0); // Step failures wait for the next periodic run.
        }
        "CUTOFF" => out.extend(r.long()?.saturating_sub(24 * 60 * 60 * 1_000).to_be_bytes()),
        command => return super::download_failure::timing(command, r),
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn packet(command: &str) -> Vec<u8> {
        let mut data = Vec::new();
        put_text(&mut data, command);
        data
    }

    #[test]
    fn work_requests_preserve_constraints_and_backoff() {
        for (delay, interval) in [
            (None, 43_200_000),
            (Some(i64::MIN), 1_000),
            (Some(999), 1_000),
            (Some(12_345), 12_345),
            (Some(i64::MAX), i64::MAX / 2),
        ] {
            let mut data = packet(if delay.is_some() {
                "WAKEUP"
            } else {
                "PERIODIC"
            });
            if let Some(ms) = delay {
                data.extend(ms.to_be_bytes());
            }
            let out = crate::media::run(727, &data).unwrap();
            let mut r = Reader(&out);
            assert_eq!(r.long(), Some(interval));
            assert_eq!(r.text(), Some("CONNECTED"));
            assert_eq!(flag(&mut r), Some(delay.is_none()));
            assert_eq!(r.text(), Some("EXPONENTIAL"));
            assert_eq!(r.long(), Some(30_000));
            assert_eq!(
                r.text(),
                Some(if delay.is_some() { "REPLACE" } else { "UPDATE" })
            );
            assert!(r.finish().is_some());
        }
    }

    #[test]
    fn retry_only_when_gallery_resume_failed() {
        for resumed in [0_i32, 1] {
            let mut data = packet("RESUMED");
            put_int(&mut data, resumed);
            assert_eq!(
                crate::media::run(727, &data).unwrap(),
                (1 - resumed).to_be_bytes()
            );
        }
    }

    #[test]
    fn maintenance_preserves_privacy_and_local_cleanup() {
        for (facts, expected) in [
            ([1, 0, 1], [1, 1, 1, 0]),
            ([1, 0, 0], [0, 1, 1, 0]),
            ([1, 1, 1], [0, 0, 1, 0]),
            ([0, 0, 1], [0, 0, 1, 0]),
        ] {
            let mut data = packet("MAINTENANCE");
            data.extend(facts.into_iter().flat_map(i32::to_be_bytes));
            let out = crate::media::run(727, &data).unwrap();
            assert_eq!(
                out,
                expected
                    .into_iter()
                    .flat_map(i32::to_be_bytes)
                    .collect::<Vec<_>>()
            );
        }
        let mut data = packet("CUTOFF");
        data.extend(86_400_001_i64.to_be_bytes());
        assert_eq!(crate::media::run(727, &data).unwrap(), 1_i64.to_be_bytes());
    }

    #[test]
    fn malformed_schedules_are_rejected() {
        for command in ["UNKNOWN", "WAKEUP", "TIMER", "MAINTENANCE", "INLINE"] {
            assert_eq!(crate::media::run(727, &packet(command)), None);
        }
        for command in ["RESUMED", "PERIODIC"] {
            let mut data = packet(command);
            put_int(&mut data, 2);
            assert_eq!(crate::media::run(727, &data), None);
        }
    }

    #[test]
    fn video_revocation_blocks_both_periodic_and_deferred_checkpoints() {
        for (fields, command) in [
            ([4, 0, 1], "IGNORE"),
            ([4, 1, 1], "POLL"),
            ([5, 0, 0], "IGNORE"),
            ([5, 1, 1], "IGNORE"),
            ([5, 1, 0], "CHECKPOINT"),
            ([3, 0, 1], "IGNORE"),
            ([3, 1, 0], "STOP"),
            ([3, 1, 1], "PRESENT"),
        ] {
            let bytes: Vec<_> = fields.into_iter().flat_map(i32::to_be_bytes).collect();
            let out = crate::media::run(719, &bytes).unwrap();
            let mut r = Reader(&out);
            assert_eq!(r.text(), Some(command));
            if command == "POLL" {
                assert_eq!(r.long(), Some(5_000));
            }
            assert!(r.finish().is_some());
        }
        assert_eq!(crate::media::run(719, &[0; 16]), None);
    }
}
