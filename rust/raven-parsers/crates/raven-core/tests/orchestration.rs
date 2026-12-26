use raven_core::{orchestration::run, put_int, put_text, wire::Reader};

fn frame(words: &[i32]) -> Vec<u8> {
    words.iter().flat_map(|n| n.to_be_bytes()).collect()
}

fn call(kind: i32, words: &[i32]) -> Vec<i32> {
    let bytes = run(kind, &frame(words)).expect("valid work command");
    let mut reader = Reader(&bytes);
    let mut values = Vec::new();
    while !reader.0.is_empty() {
        values.push(reader.int().unwrap());
    }
    values
}

#[test]
fn cancelled_waiters_do_not_take_a_slot_or_delay_fifo_successors() {
    let first = call(860, &[0, 2]);
    let queue = first[0];
    let second = call(860, &[queue, 2]);
    let third = call(860, &[queue, 2]);
    let fourth = call(860, &[queue, 2]);
    assert_eq!([first[2], second[2], third[2], fourth[2]], [1, 1, 0, 0]);
    assert!(run(861, &frame(&[queue, first[1], 0])).is_none());
    assert_eq!(call(861, &[queue, third[1]]), [0, 0]);
    assert_eq!(call(861, &[queue, first[1]]), [fourth[1], 0]);
    assert!(run(861, &frame(&[queue, first[1]])).is_none());
    assert_eq!(call(861, &[queue, fourth[1]]), [0, 0]);
    assert_eq!(call(861, &[queue, second[1]]), [0, 1]);
    assert!(run(860, &frame(&[queue, 2])).is_none());
}

#[test]
fn explicit_page_advance_then_bounded_implicit_next_and_no_replay() {
    let start = call(862, &[0, 7, 0, 3, 0, 4, 1, 1, 5, 2]);
    let id = start[0];
    assert_eq!(start[1], 5);
    assert_eq!(call(863, &[id, 0, 7, 0, 3, 0, 4, 5, 1, 9, 1, 1]), [1, 9]);
    assert!(run(863, &frame(&[id, 0, 7, 0, 3, 0, 4, 5, 0, 1, 1])).is_none());
    assert_eq!(call(863, &[id, 0, 7, 0, 3, 0, 4, 9, 0, 1, 1]), [1, 10]);
    assert_eq!(call(863, &[id, 0, 7, 0, 3, 0, 4, 10, 0, 1, 1]), [0]);
    assert_eq!(call(864, &[id]), [1]);
    assert_eq!(call(864, &[id]), [0]);
}

#[test]
fn intent_session_and_route_changes_each_invalidate_pending_pages() {
    for field in [2, 4, 6] {
        let id = call(862, &[0, 7, 0, 3, 0, 4, 1, 0, 3])[0];
        let mut event = [id, 0, 7, 0, 3, 0, 4, 2, 0, 1, 1];
        event[field] += 1;
        assert_eq!(call(863, &event), [-1]);
        assert_eq!(call(864, &[id]), [1]);
    }
}

#[test]
fn cursor_history_is_local_to_a_window_and_ignores_stale_events() {
    let id = call(862, &[0, 7, 0, 3, 0, 4, 1, 0, 3])[0];
    let progress = |page, route, before, after, advanced| {
        let mut row = frame(&[id, 0, 7, 0, 3, 0, route, page, 1]);
        put_text(&mut row, before);
        put_text(&mut row, after);
        put_int(&mut row, advanced);
        Reader(&run(866, &row).unwrap()).int().unwrap()
    };
    assert_eq!(progress(2, 5, "a", "b", 0), 0);
    assert_eq!(progress(2, 4, "a", "b", 0), 1);
    assert_eq!(call(863, &[id, 0, 7, 0, 3, 0, 4, 2, 0, 1, 1]), [1, 3]);
    assert_eq!(progress(3, 4, "b", "a", 0), 0);
    assert_eq!(progress(3, 4, "b", "b", 1), 1);
    assert_eq!(call(864, &[id]), [1]);
}

#[test]
fn page_acceptance_is_atomic_and_rejects_replays_and_malformed_frames() {
    let id = call(862, &[0, 7, 0, 3, 0, 4, 1, 0, 3])[0];
    let response = |page, previous, next| {
        let mut row = frame(&[id, 0, 7, 0, 3, 0, 4, page, 0, 1, 1, 1]);
        put_text(&mut row, previous);
        put_int(&mut row, 1);
        put_text(&mut row, next);
        put_int(&mut row, 0);
        row
    };
    let first = response(2, "a", "b");
    let mut invalid = first.clone();
    put_int(&mut invalid, 1);
    assert!(run(867, &invalid).is_none());
    assert!(run(867, &first[..first.len() - 1]).is_none());
    std::thread::scope(|scope| {
        let concurrent = scope.spawn(|| run(867, &first).unwrap());
        let mut results = [run(867, &first).unwrap(), concurrent.join().unwrap()];
        results.sort();
        assert_eq!(results, [frame(&[0, 0, 0, 0]), frame(&[1, 1, 1, 3])]);
    });
    assert_eq!(
        run(867, &response(3, "b", "a")).unwrap(),
        frame(&[1, 0, 0, 3])
    );
    assert_eq!(call(864, &[id]), [1]);
}

#[test]
fn baseline_force_and_due_time_take_precedence_over_unread_and_completed() {
    let skip = |kind, unread, force, next, title| {
        let mut row = frame(&[kind, unread, force, 0, 10, 1, 0, next]);
        put_text(&mut row, title);
        let result = run(865, &row).unwrap();
        put_int(&mut row, 1);
        assert!(run(865, &row).is_none());
        Reader(&result).int().unwrap()
    };
    assert_eq!(skip(0, 1, 0, 12, ""), 0);
    assert_eq!(skip(1, 1, 0, 9, ""), 1);
    assert_eq!(skip(1, 0, 0, 10, ""), 0);
    assert_eq!(skip(1, 0, 0, 11, ""), 1);
    assert_eq!(skip(2, 0, 0, 8, "A [COMPLETED]"), 1);
    assert_eq!(skip(2, 0, 1, 12, "A 已完结"), 0);
}

fn scoped(cursor: &str) -> i32 {
    let mut open = frame(&[0, 7, 0, 3, 0, 4, 1, 0, 4, 1]);
    put_text(&mut open, cursor);
    let start = run(868, &open).unwrap();
    let mut r = Reader(&start);
    let handle = r.int().unwrap();
    assert_eq!(r.int(), Some(2));
    assert_eq!(r.int(), Some(1));
    r.finish().unwrap();
    handle
}

fn scoped_response(id: i32, page: i32, ticket: i32, cursor: &str) -> Vec<u8> {
    // Cursor-only paging can keep the same explicit page number.
    let mut input = frame(&[id, 0, 7, 0, 3, 0, 4, page, ticket, 1, page, 1, 1, 1]);
    put_text(&mut input, cursor);
    put_int(&mut input, 0);
    input
}

#[test]
fn scoped_cursor_issues_once_even_when_the_next_page_number_is_unchanged() {
    let id = scoped("first");
    let response = scoped_response(id, 2, 1, "续页");
    let mut malformed = response.clone();
    put_int(&mut malformed, 0);
    assert!(run(869, &malformed).is_none());
    assert!(run(869, &response[..response.len() - 1]).is_none());
    assert!(run(863, &frame(&[id, 0, 7, 0, 3, 0, 4, 2, 0, 1, 1])).is_none());
    let rejected = frame(&[0; 6]);
    assert_eq!(
        run(869, &scoped_response(id, 9, 1, "late")),
        Some(rejected.clone())
    );
    let mut continuation = frame(&[1, 1, 1, 2, 2, 1]);
    put_text(&mut continuation, "续页");
    assert_eq!(run(869, &response), Some(continuation));
    assert_eq!(run(869, &response), Some(rejected));
    assert_eq!(
        run(869, &scoped_response(id, 2, 2, "first")),
        Some(frame(&[1, 0, 0, 2, 0, 0]))
    );
    assert_eq!(call(864, &[id]), [1]);
    assert!(run(869, &response).is_none());
}

#[test]
fn scoped_stale_epochs_revoke_the_pending_cursor_without_affecting_other_windows() {
    for offset in [4, 12, 20] {
        let id = scoped("first");
        let other = scoped("other");
        let response = scoped_response(id, 2, 1, "second");
        let mut stale = response.clone();
        stale[offset + 7] += 1;
        assert_eq!(run(869, &stale), Some(frame(&[0; 6])));
        assert_eq!(run(869, &response), Some(frame(&[0; 6])));
        let mut accepted = frame(&[1, 1, 1, 2, 2, 1]);
        put_text(&mut accepted, "first");
        assert_eq!(
            run(869, &scoped_response(other, 2, 1, "first")),
            Some(accepted)
        );
        assert_eq!(call(864, &[id]), [1]);
        assert_eq!(call(864, &[other]), [1]);
    }
}
