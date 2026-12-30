use raven_core::{put_int, put_text, run_operation};

fn inputs(event: &str, flags: &[i32]) -> Vec<u8> {
    let mut frame = Vec::new();
    for word in event.split_whitespace() {
        put_text(&mut frame, word);
    }
    for &flag in flags {
        put_int(&mut frame, flag);
    }
    frame
}

fn check(mut frame: Vec<u8>, expected: &[i32]) {
    let bytes = expected.iter().flat_map(|n| n.to_be_bytes()).collect();
    assert_eq!(run_operation(875, &mut frame, 0, 0, false), Some(bytes));
}

#[test]
fn index_budget_requires_an_exact_local_unauthenticated_read() {
    check(inputs("OPEN feed", &[1, 0, 0, 0, 1]), &[24, 60_000, 1, 0]);
    check(inputs("OPEN home", &[1, 0, 0, 0, 1]), &[24, 20_000, 0, 0]);
    check(inputs("OPEN search", &[1, 0, 0, 0, 1]), &[24, 45_000, 0, 0]);
    check(inputs("OPEN feed", &[0, 0, 0, 0, 0]), &[12, 20_000, 0, 0]);
    check(
        inputs("OPEN inspect", &[1, 0, 0, 0, 0]),
        &[12, 20_000, 0, 0],
    );
    for signed in [0, 1] {
        for login in [0, 1] {
            for handle in [0, 1] {
                for same_site in [0, 1] {
                    let index = signed == 0 && login == 0 && same_site == 1;
                    let timeout = if index { 60_000 } else { 20_000 };
                    check(
                        inputs("OPEN video", &[1, signed, login, handle, same_site]),
                        &[
                            12,
                            timeout,
                            index.into(),
                            (login == 0 && handle == 0).into(),
                        ],
                    );
                }
            }
        }
    }
}

#[test]
fn session_requires_all_three_session_facts_on_an_eligible_read() {
    for mask in 0..64 {
        let flags: Vec<_> = (0..6).map(|bit| (mask >> bit) & 1).collect();
        let read = flags[..3] == [0, 0, 1];
        let session = read && flags[3..] == [1, 1, 1];
        for ms in [i64::MIN, 0, 1, 39_999, 40_000, i64::MAX] {
            let mut frame = inputs("REQUEST", &flags);
            frame.extend(ms.to_be_bytes());
            let timeout = if read { ms.clamp(0, 40_000) as i32 } else { 0 };
            check(frame, &[session.into(), timeout]);
        }
    }
}

#[test]
fn recovery_rejects_each_unsafe_fact_or_any_later_read() {
    let allowed = [1, 1, 1, 1, 0, 1, 0, 0, 1];
    check(inputs("RETRY", &allowed), &[1]);
    for i in 0..allowed.len() {
        let mut flags = allowed;
        flags[i] = if i == 1 { 2 } else { 1 - flags[i] };
        check(inputs("RETRY", &flags), &[0]);
    }
}

#[test]
fn malformed_calls_do_not_receive_settings_or_retry_permission() {
    for mut frame in [
        inputs("OPEN feed", &[1, 0, 0, 0]),
        inputs("OPEN video", &[1, 0, 2, 0, 0]),
        inputs("REQUEST", &[0, 0, 1, 1, 1, 1, 0]),
        inputs("RETRY", &[1, 1, 1, 1, 0, 1, 0, 0, 1, 1]),
        inputs("RETRY", &[1, 1, 1, 1, 0, 1, 0, 0, -1]),
        inputs("UNKNOWN", &[]),
    ] {
        assert_eq!(run_operation(875, &mut frame, 0, 0, false), None);
    }
}
