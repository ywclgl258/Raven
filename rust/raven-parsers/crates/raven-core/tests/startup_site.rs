use raven_core::{put_int, put_text, run_operation};

#[test]
fn startup_site_rejects_partial_frames_and_never_warms_a_private_site() {
    let mut frame = Vec::new();
    put_text(&mut frame, "hidden");
    put_text(&mut frame, "private");
    put_int(&mut frame, 0);
    for ids in [
        &["first", "hidden", "private"][..],
        &["hidden"],
        &["private"],
    ] {
        put_int(&mut frame, ids.len() as i32);
        for id in ids {
            put_text(&mut frame, id);
        }
    }
    for end in 0..frame.len() {
        assert_eq!(run_operation(876, &mut frame[..end], 0, 0, false), None);
    }
    let mut expected = Vec::new();
    put_text(&mut expected, "private");
    put_int(&mut expected, 0);
    put_text(&mut expected, "");
    assert_eq!(run_operation(876, &mut frame, 0, 0, false), Some(expected));
    frame.push(0);
    assert_eq!(run_operation(876, &mut frame, 0, 0, false), None);
}
