//! Background handoff and service lifecycle. Only identity comparisons cross
//! the wire; Android keeps session handles and checks access to private metadata.
use super::flag;
use crate::{put_text, wire::Reader};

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

#[cfg(test)]
mod tests {
    use super::*;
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
