//! Android app-lock decisions. Platform credentials and biometric prompts never cross this wire.
use crate::wire::{flag, Reader};
use crate::{put_int, put_text};

pub(super) fn run(mut r: Reader<'_>) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    match r.int()? {
        1 => {
            let pin = flag(&mut r)?;
            let configured = flag(&mut r)?;
            let explicitly_disabled = flag(&mut r)?;
            let initialized = flag(&mut r)?;
            let locked = flag(&mut r)?;
            let guest = flag(&mut r)?;
            let was_recovery = flag(&mut r)?;
            let enabled = pin && (configured || !explicitly_disabled);
            let recovery = enabled && !configured;
            let next_locked = enabled && (!initialized || locked || (recovery && !was_recovery));
            for value in [next_locked, enabled && !recovery && guest, recovery] {
                put_int(&mut out, i32::from(value));
            }
        }
        2 => {
            let secure = flag(&mut r)?;
            let private = flag(&mut r)?;
            let initialized = flag(&mut r)?;
            let locked = flag(&mut r)?;
            let trusted_settings = flag(&mut r)?;
            put_int(
                &mut out,
                i32::from(secure || private || !initialized || locked || !trusted_settings),
            );
        }
        3 => {
            let initialized = flag(&mut r)?;
            let locked = flag(&mut r)?;
            let verifying = flag(&mut r)?;
            let expected = r.long()?;
            let current = r.long()?;
            put_int(
                &mut out,
                i32::from(initialized && locked && !verifying && expected == current),
            );
        }
        4 => {
            let pin = flag(&mut r)?;
            let configured = flag(&mut r)?;
            let explicitly_disabled = flag(&mut r)?;
            let seconds = r.int()?;
            let timeout = if pin && (configured || !explicitly_disabled) {
                i64::from(seconds.max(0)) * 1000
            } else {
                -1
            };
            out.extend_from_slice(&timeout.to_be_bytes());
        }
        10 => {
            let sdk_int = r.int()?;
            let (mode, apply_mask) = match sdk_int {
                ..=27 => (0, false),
                28 => (1, false),
                29 => (2, false),
                _ => (3, true),
            };
            put_int(&mut out, mode);
            put_int(&mut out, i32::from(apply_mask));
        }
        11 => {
            let sdk_int = r.int()?;
            let manager_available = flag(&mut r)?;
            let has_result = flag(&mut r)?;
            let can_auth_result = r.int()?;
            let success_code = r.int()?;
            let allowed = match sdk_int {
                ..=27 => false,
                28 => true,
                _ => manager_available && has_result && can_auth_result == success_code,
            };
            put_int(&mut out, i32::from(allowed));
        }
        12 => {
            let error_code = r.int()?;
            let user_canceled_code = r.int()?;
            let canceled_code = r.int()?;
            put_int(
                &mut out,
                i32::from(error_code != user_canceled_code && error_code != canceled_code),
            );
        }
        13 => {
            let is_default_alias = flag(&mut r)?;
            let alias_label = r.text()?;
            let title = if !is_default_alias {
                let clean = alias_label.trim();
                if !clean.is_empty()
                    && !clean.to_lowercase().contains("raven")
                    && !clean.contains("渡鸦")
                {
                    format!("解锁 {clean}")
                } else {
                    "验证身份以继续".to_owned()
                }
            } else {
                "验证身份以继续".to_owned()
            };
            put_text(&mut out, &title);
        }
        14 => {
            let has_playback = flag(&mut r)?;
            let lock_initialized = flag(&mut r)?;
            let is_locked = flag(&mut r)?;
            let is_decoy = flag(&mut r)?;
            let media_id = r.text()?;
            let work_url = r.text()?;
            let allowed = has_playback
                && lock_initialized
                && !is_locked
                && !is_decoy
                && !media_id.trim().is_empty()
                && !work_url.trim().is_empty();
            put_int(&mut out, i32::from(allowed));
        }
        _ => return None,
    }
    r.finish()?;
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn policy(words: &[i32]) -> Option<Vec<u8>> {
        let data: Vec<u8> = words.iter().flat_map(|word| word.to_be_bytes()).collect();
        run(Reader(&data))
    }

    #[test]
    fn preferences_can_trigger_owner_recovery_without_a_guest_session() {
        for (input, expected) in [
            ([1, 1, 0, 0, 0, 0, 0], [1i32, 0, 0]),
            ([1, 0, 0, 1, 0, 1, 0], [1, 0, 1]),
            ([1, 0, 0, 1, 0, 0, 1], [0, 0, 1]),
            ([1, 0, 1, 1, 1, 1, 1], [0, 0, 0]),
            ([0, 1, 0, 1, 1, 1, 1], [0, 0, 0]),
            ([1, 1, 0, 1, 0, 1, 0], [0, 1, 0]),
        ] {
            let mut args = vec![1];
            args.extend(input);
            let bytes: Vec<u8> = expected.iter().flat_map(|n| n.to_be_bytes()).collect();
            assert_eq!(policy(&args), Some(bytes));
        }
    }

    #[test]
    fn only_trusted_unlocked_non_private_window_can_clear_secure() {
        for bits in 0..32 {
            let flags = (0..5).map(|i| (bits >> i) & 1).collect::<Vec<i32>>();
            let mut args = vec![2];
            args.extend(flags);
            assert_eq!(
                policy(&args),
                Some(i32::from(bits != 20).to_be_bytes().to_vec())
            );
        }
        for args in [
            &[2, 1, 1][..],
            &[2, 0, 0, 1, 0, 2],
            &[2, 0, 0, 1, 0, 1, 0],
            &[5],
        ] {
            assert!(policy(args).is_none());
        }
    }

    #[test]
    fn biometric_must_match_the_locked_session_and_not_a_pin_check() {
        assert_eq!(
            policy(&[3, 1, 1, 0, 0, 7, 0, 7]),
            Some(1i32.to_be_bytes().to_vec())
        );
        for args in [
            [3, 1, 1, 0, 0, 6, 0, 7],
            [3, 0, 1, 0, 0, 7, 0, 7],
            [3, 1, 0, 0, 0, 7, 0, 7],
            [3, 1, 1, 1, 0, 7, 0, 7],
        ] {
            assert_eq!(policy(&args), Some(0i32.to_be_bytes().to_vec()));
        }
    }

    #[test]
    fn timeout_is_nonnegative_and_absent_for_explicit_disable() {
        for (args, expected) in [
            ([4, 1, 0, 0, 5], 5000i64),
            ([4, 1, 0, 1, 1], -1),
            ([4, 1, 1, 0, -9], 0),
            ([4, 0, 1, 0, 7], -1),
        ] {
            assert_eq!(policy(&args), Some(expected.to_be_bytes().to_vec()));
        }
    }

    #[test]
    fn biometric_prompt_policy_can_offer_and_error_filter() {
        for (sdk, expected_mode, expected_mask) in
            [(27, 0, 0), (28, 1, 0), (29, 2, 0), (30, 3, 1), (36, 3, 1)]
        {
            let mut expected = Vec::new();
            put_int(&mut expected, expected_mode);
            put_int(&mut expected, expected_mask);
            assert_eq!(policy(&[10, sdk]), Some(expected));
        }

        assert_eq!(
            policy(&[11, 27, 1, 1, 0, 0]),
            Some(0_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            policy(&[11, 28, 0, 0, 9, 0]),
            Some(1_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            policy(&[11, 29, 1, 1, 0, 0]),
            Some(1_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            policy(&[11, 29, 1, 0, 0, 0]),
            Some(0_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            policy(&[11, 30, 1, 1, 11, 0]),
            Some(0_i32.to_be_bytes().to_vec())
        );
        assert_eq!(
            policy(&[11, 30, 0, 1, 0, 0]),
            Some(0_i32.to_be_bytes().to_vec())
        );
        assert_eq!(policy(&[11, 30, 2, 1, 0, 0]), None);

        assert_eq!(policy(&[12, 10, 10, 5]), Some(0_i32.to_be_bytes().to_vec()));
        assert_eq!(policy(&[12, 5, 10, 5]), Some(0_i32.to_be_bytes().to_vec()));
        assert_eq!(policy(&[12, 7, 10, 5]), Some(1_i32.to_be_bytes().to_vec()));
        assert_eq!(policy(&[12, 1, 10, 5]), Some(1_i32.to_be_bytes().to_vec()));
    }

    #[test]
    fn biometric_title_and_audio_route_precheck_enforce_guards() {
        let title = |is_default: bool, label: &str| {
            let mut req = Vec::new();
            put_int(&mut req, 13);
            put_int(&mut req, i32::from(is_default));
            put_text(&mut req, label);
            let out = run(Reader(&req)).unwrap();
            let mut r = Reader(&out);
            let s = r.text().unwrap().to_owned();
            r.finish().unwrap();
            s
        };
        assert_eq!(title(true, "计算器"), "验证身份以继续");
        assert_eq!(title(false, " 备忘录 "), "解锁 备忘录");
        assert_eq!(title(false, "   "), "验证身份以继续");
        assert_eq!(title(false, "Raven 阅读"), "验证身份以继续");
        assert_eq!(title(false, "渡鸦笔记"), "验证身份以继续");

        let route = |has_pb: bool, init: bool, locked: bool, decoy: bool, id: &str, url: &str| {
            let mut req = Vec::new();
            put_int(&mut req, 14);
            for b in [has_pb, init, locked, decoy] {
                put_int(&mut req, i32::from(b));
            }
            put_text(&mut req, id);
            put_text(&mut req, url);
            let out = run(Reader(&req)).unwrap();
            Reader(&out).int().unwrap() == 1
        };
        assert!(route(
            true,
            true,
            false,
            false,
            "RJ1",
            "https://example.invalid/1"
        ));
        assert!(!route(
            false,
            true,
            false,
            false,
            "RJ1",
            "https://example.invalid/1"
        ));
        assert!(!route(
            true,
            false,
            false,
            false,
            "RJ1",
            "https://example.invalid/1"
        ));
        assert!(!route(
            true,
            true,
            true,
            false,
            "RJ1",
            "https://example.invalid/1"
        ));
        assert!(!route(
            true,
            true,
            false,
            true,
            "RJ1",
            "https://example.invalid/1"
        ));
        assert!(!route(
            true,
            true,
            false,
            false,
            "  ",
            "https://example.invalid/1"
        ));
        assert!(!route(true, true, false, false, "RJ1", ""));

        let mut trailing = Vec::new();
        put_int(&mut trailing, 10);
        put_int(&mut trailing, 30);
        trailing.push(0);
        assert!(run(Reader(&trailing)).is_none());
    }
}
