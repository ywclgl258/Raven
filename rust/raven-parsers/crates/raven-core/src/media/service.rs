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

fn notification_visibility(enabled: bool, redact: bool) -> &'static str {
    match (enabled, redact) {
        (false, _) => "SKIP",
        (true, true) => "REDACTED",
        (true, false) => "NORMAL",
    }
}

pub(super) fn schedule(r: &mut Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match r.text()? {
        "DOWNLOAD_NETWORK" => {
            let connected = flag(r)?;
            let metered = flag(r)?;
            let unmetered_only = flag(r)?;
            let allowed = connected && (!unmetered_only || !metered);
            put_int(&mut out, i32::from(allowed));
        }
        command @ ("WAKEUP" | "QUEUE_WAKEUP" | "PERIODIC") => {
            let periodic = command == "PERIODIC";
            let queue = command == "QUEUE_WAKEUP";
            let interval = if periodic {
                12 * 60 * 60 * 1_000
            } else {
                // Leave room for WorkManager to add wall time to the initial delay.
                r.long()?.clamp(if queue { 0 } else { 1_000 }, i64::MAX / 2)
            };
            out.extend(interval.to_be_bytes());
            put_text(&mut out, "CONNECTED");
            put_int(&mut out, i32::from(periodic)); // battery not low
            put_text(&mut out, if queue { "LINEAR" } else { "EXPONENTIAL" });
            out.extend(30_000_i64.to_be_bytes());
            // A queue is rescanned on every commit. A second wakeup must not cancel
            // the worker that just published progress.
            put_text(
                &mut out,
                match command {
                    "PERIODIC" => "UPDATE",
                    "QUEUE_WAKEUP" => "KEEP",
                    _ => "REPLACE",
                },
            );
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
        // Gate each host read separately: settings can change while sync runs.
        "UPDATE_DISCOVERED" => {
            let subscriptions = r.int()?;
            let series = r.int()?;
            if subscriptions < 0 || series < 0 {
                return None;
            }
            put_int(&mut out, i32::from(subscriptions > 0 || series > 0));
        }
        "UPDATE_VISIBILITY" => {
            let enabled = flag(r)?;
            let locked = flag(r)?;
            let incognito = flag(r)?;
            let secure = flag(r)?;
            put_text(
                &mut out,
                notification_visibility(enabled, locked || incognito || secure),
            );
        }
        "UPDATE_NOTIFICATION" => {
            let unread = r.int()?;
            let private = flag(r)?;
            let disguised = flag(r)?;
            put_text(
                &mut out,
                notification_visibility(unread > 0, private || disguised),
            );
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
    fn queue_wakeup_never_replaces_the_worker_delivering_progress() {
        for (delay, expected) in [(i64::MIN, 0), (0, 0), (213, 213), (i64::MAX, i64::MAX / 2)] {
            let mut data = packet("QUEUE_WAKEUP");
            data.extend(delay.to_be_bytes());
            let out = crate::media::run(727, &data).expect("queue schedule");
            let mut reader = Reader(&out);
            assert_eq!(reader.long(), Some(expected));
            assert_eq!(reader.text(), Some("CONNECTED"));
            assert_eq!(flag(&mut reader), Some(false));
            assert_eq!(reader.text(), Some("LINEAR"));
            assert_eq!(reader.long(), Some(30_000));
            assert_eq!(reader.text(), Some("KEEP"));
            assert!(reader.finish().is_some());
        }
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

    fn update_request(command: &str, facts: &[i32]) -> Option<Vec<u8>> {
        let mut data = packet(command);
        data.extend(facts.iter().flat_map(|v| v.to_be_bytes()));
        crate::media::run(727, &data)
    }

    #[test]
    fn only_new_items_request_current_notification_settings() {
        for (counts, read) in [
            ([0, 0], 0_i32),
            ([0, 1], 1),
            ([1, 0], 1),
            ([i32::MAX, i32::MAX], 1),
        ] {
            assert_eq!(
                update_request("UPDATE_DISCOVERED", &counts).unwrap(),
                read.to_be_bytes()
            );
        }
    }

    #[test]
    fn notification_uses_post_sync_settings_and_current_launcher_state() {
        for mask in 0..8 {
            let privacy = [mask & 1, (mask >> 1) & 1, (mask >> 2) & 1];
            for enabled in [0, 1] {
                let [lock, incognito, secure] = privacy;
                let reply =
                    update_request("UPDATE_VISIBILITY", &[enabled, lock, incognito, secure]);
                let expected = match (enabled, mask) {
                    (0, _) => "SKIP",
                    (_, 0) => "NORMAL",
                    _ => "REDACTED",
                };
                assert_eq!(reply, Some(packet(expected)));
            }
        }
        for (facts, expected) in [
            ([-1, 0, 0], "SKIP"),
            ([0, 1, 1], "SKIP"),
            ([7, 0, 0], "NORMAL"),
            ([7, 1, 0], "REDACTED"),
            ([7, 0, 1], "REDACTED"),
            ([7, 1, 1], "REDACTED"),
        ] {
            assert_eq!(
                update_request("UPDATE_NOTIFICATION", &facts),
                Some(packet(expected))
            );
        }
    }

    #[test]
    fn malformed_update_requests_never_authorize_public_display() {
        for (command, facts) in [
            ("UPDATE_DISCOVERED", &[1, 0][..]),
            ("UPDATE_VISIBILITY", &[1, 0, 0, 0]),
            ("UPDATE_NOTIFICATION", &[1, 0, 0]),
        ] {
            let mut data = packet(command);
            for &value in facts {
                put_int(&mut data, value);
            }
            assert_eq!(crate::media::run(727, &data[..data.len() - 1]), None);
            data.push(0);
            assert_eq!(crate::media::run(727, &data), None);
        }
        assert_eq!(update_request("UPDATE_DISCOVERED", &[-1, 1]), None);
        assert_eq!(update_request("UPDATE_VISIBILITY", &[1, 0, 2, 0]), None);
        assert_eq!(update_request("UPDATE_NOTIFICATION", &[1, 0, -1]), None);
    }

    #[test]
    fn download_network_requires_connection_and_respects_unmetered_only() {
        for connected in [0, 1] {
            for metered in [0, 1] {
                for unmetered_only in [0, 1] {
                    let expected =
                        i32::from(connected == 1 && (unmetered_only == 0 || metered == 0));
                    assert_eq!(
                        update_request("DOWNLOAD_NETWORK", &[connected, metered, unmetered_only]),
                        Some(expected.to_be_bytes().to_vec()),
                        "connected={connected}, metered={metered}, unmetered_only={unmetered_only}",
                    );
                }
            }
        }
        let mut frame = packet("DOWNLOAD_NETWORK");
        for value in [1, 0, 1] {
            put_int(&mut frame, value);
        }
        assert_eq!(crate::media::run(727, &frame[..frame.len() - 1]), None);
        frame.push(0);
        assert_eq!(crate::media::run(727, &frame), None);
        assert_eq!(update_request("DOWNLOAD_NETWORK", &[2, 0, 0]), None);
        assert_eq!(update_request("DOWNLOAD_NETWORK", &[1, -1, 0]), None);
        assert_eq!(update_request("DOWNLOAD_NETWORK", &[1, 0, 2]), None);
    }

    #[test]
    fn malformed_schedules_are_rejected() {
        for command in [
            "UNKNOWN",
            "WAKEUP",
            "QUEUE_WAKEUP",
            "TIMER",
            "MAINTENANCE",
            "INLINE",
        ] {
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
