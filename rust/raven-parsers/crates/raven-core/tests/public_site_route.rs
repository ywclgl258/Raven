use raven_core::{put_int, put_text, run_operation};

fn request(event: &str, flags: &[i32]) -> Vec<u8> {
    let mut frame = Vec::new();
    put_text(&mut frame, event);
    for &flag in flags {
        put_int(&mut frame, flag);
    }
    frame
}

fn route(event: &str, flags: &[i32], expected: &str) {
    let mut frame = request(event, flags);
    assert_eq!(
        run_operation(874, &mut frame, 0, 0, false),
        Some(request(expected, &[])),
        "{event} {flags:?}"
    );
}

#[test]
fn a_public_worker_requires_all_host_restrictions_to_be_clear() {
    for mask in 0..32 {
        let mut flags = vec![1];
        flags.extend((0..5).map(|bit| (mask >> bit) & 1));
        route("START", &flags, if mask == 0 { "WORKER" } else { "HOST" });
    }
    route("SUCCESS", &[1, 0], "ACCEPT");
    route("SUCCESS", &[1, 1], "HOST");
}

#[test]
fn special_reads_choose_the_host_before_requesting_session_state() {
    for event in ["FEED", "GALLERY", "CHAPTER"] {
        route(event, &[1, 1], "HOST");
        route(event, &[1, 0], "START");
        route(event, &[0, 0], "START");
    }
    route("TYPED_HOME", &[1], "HOST");
    route("TYPED_HOME", &[0], "START");
}

#[test]
fn home_streams_keep_the_host_updates_or_start_a_language_only_read() {
    for typed in [0, 1] {
        route("HOME_UPDATES", &[0, typed], "START");
        for mask in 0..32 {
            let mut flags = vec![1, typed];
            flags.extend((0..5).map(|bit| (mask >> bit) & 1));
            let expected = if typed == 1 || mask != 0 {
                "HOST"
            } else {
                "START"
            };
            route("HOME_UPDATES", &flags, expected);
        }
    }
}

#[test]
fn a_worker_only_source_never_attempts_a_missing_adapter() {
    route("START", &[0], "WORKER");
    route("SUCCESS", &[0], "ACCEPT");
    route("INVALID_REPLY", &[0], "PARSE_ERROR");
    route("SITE_ERROR", &[0], "PROPAGATE");
    route("TRUNCATED", &[0, 0], "PROPAGATE");
}

#[test]
fn only_an_incompatible_worker_disables_future_attempts() {
    route("INVALID_REPLY", &[1], "DISABLE_AND_HOST");
    route("SITE_ERROR", &[1], "HOST");
    route("TRUNCATED", &[1, 0], "HOST");
    for adapter in [0, 1] {
        route("CANCELLED", &[adapter], "PROPAGATE");
        route("TRUNCATED", &[adapter, 1], "PROPAGATE");
        route("INDEX_FAILURE", &[adapter], "INDEX_ERROR");
    }
}

#[test]
fn partial_unknown_and_overlong_events_do_not_choose_a_route() {
    for (event, flags) in [
        ("START", &[1, 0, 0, 0, 0][..]),
        ("START", &[1, 0, 0, 2, 0, 0]),
        ("START", &[0, 1]),
        ("TYPED_HOME", &[1, 1]),
        ("HOME_UPDATES", &[1, 1]),
        ("HOME_UPDATES", &[1, 1, 1, 0, 0, 0, 2]),
        ("HOME_UPDATES", &[0, 0, 0]),
        ("FEED", &[0, 1]),
        ("GALLERY", &[0, 1]),
        ("CHAPTER", &[0, 1]),
        ("FEED", &[1, -1]),
        ("GALLERY", &[1]),
        ("CHAPTER", &[1, 0, 1]),
        ("SUCCESS", &[1]),
        ("SUCCESS", &[1, -1]),
        ("TRUNCATED", &[1]),
        ("SITE_ERROR", &[1, 0]),
        ("INVALID_REPLY", &[2]),
        ("UNKNOWN", &[1]),
    ] {
        assert_eq!(
            run_operation(874, &mut request(event, flags), 0, 0, false),
            None
        );
    }
}
